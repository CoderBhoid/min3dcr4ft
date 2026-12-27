package dev.mine3d.adapter;

import com.google.gson.JsonObject;
import dev.mine3d.body.AimActionGate;
import dev.mine3d.body.AimConfig;
import dev.mine3d.body.AimDecision;
import dev.mine3d.body.BodyIntent;
import dev.mine3d.body.CellCondition;
import dev.mine3d.body.DoorTraversal;
import dev.mine3d.body.NativeAStarPathfinder;
import dev.mine3d.body.PathResult;
import dev.mine3d.body.PathingConstraints;
import dev.mine3d.body.SmoothLookController;
import dev.mine3d.body.StandTileSelector;
import dev.mine3d.body.StuckWatchdog;
import dev.mine3d.body.WalkabilityGrid;
import dev.mine3d.bridge.mcp.SseEventHub;
import dev.mine3d.bridge.spi.ToolResult;
import dev.mine3d.builder.craft.CraftIngredient;
import dev.mine3d.builder.craft.CraftPlan;
import dev.mine3d.builder.craft.CraftPlanResult;
import dev.mine3d.builder.craft.SlotAssignment;
import dev.mine3d.builder.craft.SurvivalCraftPlanner;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EphemeralEventBuffer;
import dev.mine3d.spatial.InteractableKind;
import dev.mine3d.spatial.InteractableRecord;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SpatialMemoryStore;
import dev.mine3d.spatial.WorldEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

final class SurvivalInteractionRunner {
    private static final Logger LOGGER = LoggerFactory.getLogger(Mine3DMod.MOD_ID + "-interaction");

    private static final double CONTAINER_REACH_DIST = 4.0;
    private static final double STAND_REACH_DIST = 3.8;
    private static final double MAX_DOOR_REACH_DIST = 4.45;
    private static final float FACING_YAW_TOLERANCE = 30.0f;
    private static final int MAX_STAND_CANDIDATE_PROBES = 32;
    private static final double INTERMEDIATE_HORIZ_TOLERANCE = 0.75;
    private static final double INTERMEDIATE_VERT_TOLERANCE = 1.5;
    private static final int MAX_STUCK_REPLANS = 3;
    private static final int DOOR_OPEN_WAIT_TICKS = 10;
    private static final int MAX_DOOR_OPEN_RETRIES = 3;
    private static final int CONTAINER_SYNC_WAIT_TICKS = 2;
    private static final int CONTAINER_OPEN_TIMEOUT_TICKS = 40;
    private static final int RESULT_SYNC_MAX_WAIT_TICKS = 10;
    private static final int TABLE_SPATIAL_RADIUS = 48;
    private static final int TABLE_LOCAL_SCAN_RADIUS = 8;
    private static final int TABLE_LOCAL_SCAN_VERTICAL = 4;

    private final ContainerSyncTracker containerTracker;
    private final AimConfig aimConfig;
    private final AimActionGate aimGate = new AimActionGate();
    private final NativeAStarPathfinder pathfinder = new NativeAStarPathfinder();
    private final PathingConstraints pathingConstraints = PathingConstraints.defaults();
    private final StuckWatchdog watchdog = StuckWatchdog.defaults();

    private volatile ActiveJob activeJob;
    private List<BlockPos3i> currentPath = new ArrayList<>();
    private int pathIndex;
    private BlockPos3i navGoal;
    private int stuckReplans;
    private int arrivedIdleTicks;
    private int nudgeToggle;
    private BlockPos3i pendingDoorPos;
    private int pendingDoorWaitTicks;
    private int pendingDoorRetries;

    SurvivalInteractionRunner(ContainerSyncTracker containerTracker, AimConfig aimConfig) {
        this.containerTracker = containerTracker;
        this.aimConfig = Objects.requireNonNull(aimConfig, "aimConfig");
    }

    boolean hasActiveJob() {
        return activeJob != null;
    }

    CompletableFuture<ToolResult> startDropItem(Minecraft mc, String rawItemId, int count, String towardPlayer) {
        if (activeJob != null) {
            return failedFuture("Another interaction is already in progress", "BUSY_WITH_INTERACTION");
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || mc.gameMode == null) {
            return failedFuture("World is not ready", "WORLD_NOT_READY");
        }
        if (count < 1) {
            return failedFuture("count must be >= 1", "INVALID_COUNT");
        }
        if (player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            return failedFuture("Close open container and clear carried item before dropping", "CONTAINER_OPEN");
        }
        if (!player.canDropItems()) {
            return failedFuture("Player cannot drop items right now", "CANNOT_DROP");
        }
        String itemId;
        try {
            itemId = InventoryOps.normalizeItemId(rawItemId);
        } catch (IllegalArgumentException e) {
            return failedFuture(e.getMessage(), "INVALID_ITEM_ID");
        }
        int available = countInventoryItem(player, itemId);
        if (available <= 0) {
            JsonObject payload = new JsonObject();
            payload.addProperty("itemId", itemId);
            payload.addProperty("available", 0);
            return failedFuture("Item not found in inventory: " + itemId, "ITEM_NOT_FOUND", payload);
        }
        UUID targetPlayerId = null;
        String resolvedPlayerName = null;
        if (towardPlayer != null && !towardPlayer.isBlank()) {
            AbstractClientPlayer matched = findTargetPlayer(level, player, towardPlayer.trim());
            if (matched == null) {
                return failedFuture("Target player not found nearby: " + towardPlayer.trim(), "PLAYER_NOT_FOUND");
            }
            targetPlayerId = matched.getUUID();
            resolvedPlayerName = matched.getGameProfile().name();
        }

        resetNavigation();
        DropJob job = new DropJob(itemId, count, Math.min(count, available), available, targetPlayerId, resolvedPlayerName);
        activeJob = job;
        return job.future;
    }

    CompletableFuture<ToolResult> startChestTransfer(
        Minecraft mc,
        BlockPos3i pos,
        String action,
        String rawItemId,
        int count
    ) {
        if (activeJob != null) {
            return failedFuture("Another interaction is already in progress", "BUSY_WITH_INTERACTION");
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || mc.gameMode == null) {
            return failedFuture("World is not ready", "WORLD_NOT_READY");
        }
        if (pos == null) {
            return failedFuture("pos is required", "INVALID_POS");
        }
        if (count < 1) {
            return failedFuture("count must be >= 1", "INVALID_COUNT");
        }
        String normalizedAction = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        if (!normalizedAction.equals("take") && !normalizedAction.equals("store")) {
            return failedFuture("action must be 'take' or 'store'", "INVALID_ACTION");
        }
        if (player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            return failedFuture("Close open container and clear carried item before chest transfer", "CONTAINER_OPEN");
        }
        String itemId;
        try {
            itemId = InventoryOps.normalizeItemId(rawItemId);
        } catch (IllegalArgumentException e) {
            return failedFuture(e.getMessage(), "INVALID_ITEM_ID");
        }
        if (level.isOutsideBuildHeight(pos.y()) || !level.hasChunk(pos.chunkX(), pos.chunkZ())) {
            return failedFuture("Target block chunk is not loaded", "CHUNK_NOT_LOADED");
        }
        BlockState state = level.getBlockState(new BlockPos(pos.x(), pos.y(), pos.z()));
        InteractableKind kind = BlockClassifier.interactableKind(state);
        if (!isTransferContainer(kind)) {
            return failedFuture(
                "Block at " + pos.toKeyString() + " is not a chest, barrel, or shulker box",
                "NOT_A_CONTAINER"
            );
        }
        int initialInvCount = countInventoryItem(player, itemId);
        if (normalizedAction.equals("store") && initialInvCount <= 0) {
            JsonObject payload = new JsonObject();
            payload.addProperty("itemId", itemId);
            payload.addProperty("available", 0);
            return failedFuture("Item not found in inventory: " + itemId, "ITEM_NOT_FOUND", payload);
        }

        resetNavigation();
        ChestJob job = new ChestJob(
            pos,
            kind,
            BlockClassifier.lookupBlockId(state),
            normalizedAction.equals("take"),
            itemId,
            count,
            initialInvCount
        );
        activeJob = job;
        return job.future;
    }

    CompletableFuture<ToolResult> startCraftItem(
        Minecraft mc,
        SpatialMemoryStore spatialStore,
        String rawItemId,
        int count,
        boolean useNearbyTable
    ) {
        if (activeJob != null) {
            return failedFuture("Another interaction is already in progress", "BUSY_WITH_INTERACTION");
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || mc.gameMode == null) {
            return failedFuture("World is not ready", "WORLD_NOT_READY");
        }
        if (count < 1) {
            return failedFuture("count must be >= 1", "INVALID_COUNT");
        }
        if (player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            return failedFuture("Close open container and clear carried item before crafting", "CONTAINER_OPEN");
        }
        String itemId;
        try {
            itemId = InventoryOps.normalizeItemId(rawItemId);
        } catch (IllegalArgumentException e) {
            return failedFuture(e.getMessage(), "INVALID_ITEM_ID");
        }

        Map<String, Integer> invCounts = countInventoryItems(player);
        CraftPlanResult planResult = SurvivalCraftPlanner.plan(itemId, count, invCounts);
        CraftPlan plan;
        switch (planResult) {
            case CraftPlanResult.UnknownRecipe unknown -> {
                JsonObject payload = new JsonObject();
                payload.addProperty("itemId", unknown.outputItemId());
                return failedFuture("Unknown recipe: " + unknown.outputItemId(), "UNKNOWN_RECIPE", payload);
            }
            case CraftPlanResult.MissingIngredients missing -> {
                JsonObject payload = new JsonObject();
                payload.addProperty("itemId", missing.outputItemId());
                payload.addProperty("requestedCount", missing.requestedCount());
                payload.addProperty("craftsNeeded", missing.craftsNeeded());
                payload.addProperty("requiresTable", missing.requiresTable());
                JsonObject missingJson = new JsonObject();
                for (Map.Entry<String, Integer> entry : missing.missing().entrySet()) {
                    missingJson.addProperty(entry.getKey(), entry.getValue());
                }
                payload.add("missing", missingJson);
                return failedFuture(
                    "Missing ingredients for " + missing.outputItemId(),
                    "MISSING_INGREDIENTS",
                    payload
                );
            }
            case CraftPlanResult.Ready ready -> plan = ready.plan();
        }

        BlockPos3i tablePos = null;
        if (plan.requiresTable()) {
            BlockPos3i playerPos = BlockClassifier.toBlockPos3i(player.blockPosition());
            DimensionId dimension = new DimensionId(level.dimension().identifier().toString());
            if (useNearbyTable) {
                tablePos = findCraftingTable(level, spatialStore, dimension, playerPos);
            }
            if (tablePos == null) {
                JsonObject payload = new JsonObject();
                payload.addProperty("itemId", plan.recipe().outputItemId());
                payload.addProperty("requiresTable", true);
                payload.addProperty("hasTableInInventory", invCounts.getOrDefault("minecraft:crafting_table", 0) > 0);
                payload.addProperty("planksCount", countPlanks(invCounts));
                String msg = useNearbyTable
                    ? "No crafting table found nearby for " + plan.recipe().outputItemId()
                    : "Crafting table required for " + plan.recipe().outputItemId();
                return failedFuture(msg, "CRAFTING_TABLE_REQUIRED", payload);
            }
        }

        resetNavigation();
        int initialOutputCount = countInventoryItem(player, plan.recipe().outputItemId());
        CraftJob job = new CraftJob(plan, count, plan.totalOutput(), initialOutputCount, tablePos);
        activeJob = job;
        return job.future;
    }

    void onReflexPreempt(Minecraft mc) {
        aimGate.reset();
        clearPath();
        clearPendingDoor();
    }

    void cancel(Minecraft mc) {
        ActiveJob job = activeJob;
        if (job == null) {
            return;
        }
        LocalPlayer player = mc != null ? mc.player : null;
        if (player != null && mc.gameMode != null && !player.containerMenu.getCarried().isEmpty()) {
            returnCarriedItemSafely(mc, player, player.containerMenu, job.lastPickedSourceSlot, true);
        }
        if (player != null && job.openedContainer && mc.gui != null && mc.gui.screen() instanceof AbstractContainerScreen<?>) {
            player.closeContainer();
            job.openedContainer = false;
        }
        activeJob = null;
        resetNavigation();
        job.future.complete(ToolResult.failure("Interaction aborted", "ABORTED"));
    }

    Optional<BodyIntent> tick(
        Minecraft mc,
        long gameTime,
        WalkabilityGrid walkabilityGrid,
        SpatialMemoryStore spatialStore,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        ActiveJob job = activeJob;
        if (job == null) {
            return Optional.empty();
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || mc.gameMode == null) {
            failJob(mc, job, "World is not ready", "WORLD_NOT_READY", null);
            return Optional.empty();
        }
        WalkabilityGrid navGrid = withOpenDoorsPassable(level, walkabilityGrid);
        return switch (job) {
            case DropJob drop -> tickDrop(mc, player, level, gameTime, drop, eventBuffer, sseHub);
            case ChestJob chest -> tickChest(mc, player, level, gameTime, navGrid, chest, eventBuffer, sseHub);
            case CraftJob craft -> tickCraft(mc, player, level, gameTime, navGrid, craft, eventBuffer, sseHub);
        };
    }

    private Optional<BodyIntent> tickDrop(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        long gameTime,
        DropJob job,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        job.totalTicks++;
        if (job.totalTicks > 200) {
            finishDrop(player, gameTime, job, eventBuffer, sseHub);
            return Optional.of(BodyIntent.IDLE);
        }
        if (player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            failJob(mc, job, "Container opened during drop", "CONTAINER_OPEN", null);
            return Optional.of(BodyIntent.IDLE);
        }
        if (!player.canDropItems()) {
            failJob(mc, job, "Player cannot drop items right now", "CANNOT_DROP", null);
            return Optional.of(BodyIntent.IDLE);
        }

        if (job.aiming) {
            float targetYaw = player.getYRot();
            float targetPitch = Math.max(-5.0f, Math.min(15.0f, player.getXRot()));
            BlockPos3i auditTarget = BlockClassifier.toBlockPos3i(player.blockPosition());
            LineOfSightChecker.RayCheck los = LineOfSightChecker.RayCheck.CLEAR;

            if (job.targetPlayerId != null) {
                AbstractClientPlayer target = findTargetPlayerByUuid(level, player, job.targetPlayerId);
                if (target != null) {
                    Vec3 aimPoint = target.position().add(0.0, Math.min(1.2, target.getBbHeight() * 0.7), 0.0);
                    float[] angles = anglesToward(player, aimPoint);
                    targetYaw = angles[0];
                    targetPitch = Math.max(-45.0f, Math.min(45.0f, angles[1]));
                    auditTarget = BlockClassifier.toBlockPos3i(target.blockPosition());
                    los = checkEntityClearRay(level, player, player.getEyePosition(), aimPoint);
                }
            }

            AimConfig dropAimConfig = new AimConfig(
                aimConfig.enabled(),
                aimConfig.toleranceDegrees(),
                Math.max(1, aimConfig.settleTicksBeforeAct()),
                aimConfig.postActHoldTicks(),
                aimConfig.maxLookStepDegrees()
            );
            AimDecision aim = aimGate.update(
                "drop:" + job.itemId,
                player.getYRot(),
                player.getXRot(),
                targetYaw,
                targetPitch,
                dropAimConfig,
                true
            );
            if (!aim.shouldAct()) {
                return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
            }
            BlockPos3i supportPos = BlockClassifier.toBlockPos3i(player.blockPosition()).add(0, -1, 0);
            boolean supportSolid = LineOfSightChecker.isSolidSupport(level, supportPos);
            logAimAudit("drop_item", auditTarget, aim, player, level, supportPos, supportSolid, los);
            job.aiming = false;
            return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
        }

        if (job.postThrowWait) {
            finishDrop(player, gameTime, job, eventBuffer, sseHub);
            return Optional.of(BodyIntent.IDLE);
        }

        int currentCount = countInventoryItem(player, job.itemId);
        int droppedSoFar = Math.max(0, job.initialAvailable - currentCount);
        int remaining = job.targetDrop - droppedSoFar;
        if (remaining <= 0 || job.clicksIssued >= job.targetDrop + 64) {
            job.postThrowWait = true;
            return Optional.of(BodyIntent.IDLE);
        }

        int invSlot = findInventorySlotForThrow(player, job.itemId);
        if (invSlot < 0) {
            job.postThrowWait = true;
            return Optional.of(BodyIntent.IDLE);
        }
        ItemStack stack = player.getInventory().getItem(invSlot);
        int button = remaining >= stack.getCount() ? 1 : 0;
        int menuSlot = InventoryOps.invSlotToContainerSlot(invSlot);
        mc.gameMode.handleContainerInput(InventoryMenu.CONTAINER_ID, menuSlot, button, ContainerInput.THROW, player);
        job.clicksIssued++;
        return Optional.of(BodyIntent.IDLE);
    }

    private void finishDrop(
        LocalPlayer player,
        long gameTime,
        DropJob job,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        int remainingInv = countInventoryItem(player, job.itemId);
        int dropped = Math.max(0, job.initialAvailable - remainingInv);
        activeJob = null;
        resetNavigation();

        JsonObject payload = new JsonObject();
        payload.addProperty("itemId", job.itemId);
        payload.addProperty("requested", job.requested);
        payload.addProperty("dropped", dropped);
        payload.addProperty("remainingInInventory", remainingInv);
        if (job.towardPlayerName != null) {
            payload.addProperty("towardPlayer", job.towardPlayerName);
        }

        if (dropped <= 0) {
            job.future.complete(failureResult("Failed to drop " + job.itemId, "DROP_FAILED", payload));
            return;
        }
        emitGoalCompleted(
            eventBuffer,
            sseHub,
            "drop_item",
            "Dropped " + dropped + "x " + job.itemId,
            BlockClassifier.toBlockPos3i(player.blockPosition()),
            gameTime
        );
        job.future.complete(ToolResult.success("Dropped " + dropped + "x " + job.itemId, payload.toString()));
    }

    private Optional<BodyIntent> tickChest(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        long gameTime,
        WalkabilityGrid navGrid,
        ChestJob job,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        job.totalTicks++;
        if (job.totalTicks > 560) {
            finishChest(mc, player, gameTime, job, eventBuffer, sseHub, "timeout");
            return Optional.of(BodyIntent.IDLE);
        }

        return switch (job.phase) {
            case NAV_AND_OPEN -> tickNavAndOpen(
                mc,
                player,
                level,
                navGrid,
                job,
                job.pos,
                "chest_transfer_open",
                state -> isTransferContainer(BlockClassifier.interactableKind(state)),
                () -> {
                    if (containerTracker != null) {
                        containerTracker.recordInteraction(job.pos, job.kind, job.blockId);
                    }
                    job.openedContainer = true;
                    job.waitTicks = 0;
                    job.phase = ChestPhase.WAIT_OPEN;
                },
                "Target block is no longer a container",
                "NOT_A_CONTAINER"
            );
            case WAIT_OPEN -> {
                if (mc.gui.screen() instanceof AbstractContainerScreen<?> screen
                    && screen.getMenu() != null
                    && screen.getMenu() != player.inventoryMenu) {
                    job.waitTicks++;
                    if (job.waitTicks >= CONTAINER_SYNC_WAIT_TICKS) {
                        job.waitTicks = 0;
                        job.phase = ChestPhase.TRANSFERRING;
                    }
                    yield Optional.of(BodyIntent.IDLE);
                }
                job.waitTicks++;
                if (job.waitTicks > CONTAINER_OPEN_TIMEOUT_TICKS) {
                    failJob(mc, job, "Timed out waiting for container screen to open", "CONTAINER_OPEN_TIMEOUT", null);
                }
                yield Optional.of(BodyIntent.IDLE);
            }
            case TRANSFERRING -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)
                    || screen.getMenu() == null
                    || screen.getMenu() == player.inventoryMenu) {
                    job.openedContainer = false;
                    finishChest(mc, player, gameTime, job, eventBuffer, sseHub, "container_closed");
                    yield Optional.of(BodyIntent.IDLE);
                }
                tickChestTransferStep(mc, player, screen.getMenu(), job);
                yield Optional.of(BodyIntent.IDLE);
            }
            case POST_WAIT -> {
                AbstractContainerMenu menu = (mc.gui.screen() instanceof AbstractContainerScreen<?> cs)
                    ? cs.getMenu()
                    : player.containerMenu;
                if (menu != null && !menu.getCarried().isEmpty()) {
                    if (job.actionCooldown > 0) {
                        job.actionCooldown--;
                        yield Optional.of(BodyIntent.IDLE);
                    }
                    returnCarriedItemSafely(mc, player, menu, job.lastPickedSourceSlot, !job.isTake);
                    job.actionCooldown = 1;
                    yield Optional.of(BodyIntent.IDLE);
                }
                job.waitTicks++;
                if (job.waitTicks >= CONTAINER_SYNC_WAIT_TICKS) {
                    finishChest(mc, player, gameTime, job, eventBuffer, sseHub, job.blockedReason);
                }
                yield Optional.of(BodyIntent.IDLE);
            }
        };
    }

    private void tickChestTransferStep(Minecraft mc, LocalPlayer player, AbstractContainerMenu menu, ChestJob job) {
        if (job.actionCooldown > 0) {
            job.actionCooldown--;
            return;
        }
        ItemStack carried = menu.getCarried();
        Inventory inv = player.getInventory();

        if (job.partialState == PartialState.PLACING_ONE) {
            if (carried.isEmpty()) {
                job.partialState = PartialState.NONE;
                job.actionCooldown = 1;
                return;
            }
            if (job.partialRemaining <= 0) {
                job.partialState = PartialState.RETURNING_LEFTOVER;
                return;
            }
            int destSlot = job.partialDestSlot;
            if (destSlot < 0 || !canAcceptOne(menu.getSlot(destSlot), carried)) {
                destSlot = findDestinationSlot(menu, inv, job.isTake, carried);
                job.partialDestSlot = destSlot;
            }
            if (destSlot < 0) {
                job.blockedReason = job.isTake ? "inventory_full" : "container_full";
                job.partialState = PartialState.RETURNING_LEFTOVER;
                return;
            }
            mc.gameMode.handleContainerInput(menu.containerId, destSlot, 1, ContainerInput.PICKUP, player);
            job.partialRemaining--;
            job.actionCooldown = 1;
            if (job.partialRemaining <= 0) {
                job.partialState = PartialState.RETURNING_LEFTOVER;
            }
            return;
        }

        if (job.partialState == PartialState.RETURNING_LEFTOVER) {
            if (!carried.isEmpty()) {
                returnCarriedItemSafely(mc, player, menu, job.partialSourceSlot, !job.isTake);
                if (menu.getCarried().isEmpty()) {
                    job.partialState = PartialState.NONE;
                }
                job.actionCooldown = 1;
                return;
            }
            job.partialState = PartialState.NONE;
            job.actionCooldown = 1;
            return;
        }

        if (!carried.isEmpty()) {
            returnCarriedItemSafely(mc, player, menu, job.lastPickedSourceSlot, !job.isTake);
            job.actionCooldown = 1;
            return;
        }

        int currentInvCount = countInventoryItem(player, job.itemId);
        int transferred = job.isTake
            ? Math.max(0, currentInvCount - job.initialInvCount)
            : Math.max(0, job.initialInvCount - currentInvCount);
        int remaining = job.count - transferred;
        if (remaining <= 0) {
            job.waitTicks = 0;
            job.phase = ChestPhase.POST_WAIT;
            return;
        }

        if (job.lastQuickMoveAttempts >= 2) {
            job.blockedReason = job.isTake ? "inventory_full" : "container_full";
            job.waitTicks = 0;
            job.phase = ChestPhase.POST_WAIT;
            return;
        }

        int sourceSlot = findTransferSourceSlot(menu, inv, job.isTake, job.itemId);
        if (sourceSlot < 0) {
            job.waitTicks = 0;
            job.phase = ChestPhase.POST_WAIT;
            return;
        }
        ItemStack sourceStack = menu.getSlot(sourceSlot).getItem();
        if (sourceStack.isEmpty()) {
            job.waitTicks = 0;
            job.phase = ChestPhase.POST_WAIT;
            return;
        }

        if (remaining >= sourceStack.getCount()) {
            if (findDestinationSlot(menu, inv, job.isTake, sourceStack) < 0) {
                job.blockedReason = job.isTake ? "inventory_full" : "container_full";
                job.waitTicks = 0;
                job.phase = ChestPhase.POST_WAIT;
                return;
            }
            if (job.lastQuickMoveSlot == sourceSlot && currentInvCount == job.lastQuickMoveInvCount) {
                job.lastQuickMoveAttempts++;
            } else {
                job.lastQuickMoveSlot = sourceSlot;
                job.lastQuickMoveInvCount = currentInvCount;
                job.lastQuickMoveAttempts = 1;
            }
            mc.gameMode.handleContainerInput(menu.containerId, sourceSlot, 0, ContainerInput.QUICK_MOVE, player);
            job.actionCooldown = 1;
            return;
        }

        int destSlot = findDestinationSlot(menu, inv, job.isTake, sourceStack);
        if (destSlot < 0) {
            job.blockedReason = job.isTake ? "inventory_full" : "container_full";
            job.waitTicks = 0;
            job.phase = ChestPhase.POST_WAIT;
            return;
        }
        job.partialSourceSlot = sourceSlot;
        job.lastPickedSourceSlot = sourceSlot;
        job.partialDestSlot = destSlot;
        job.partialRemaining = remaining;
        job.partialState = PartialState.PLACING_ONE;
        mc.gameMode.handleContainerInput(menu.containerId, sourceSlot, 0, ContainerInput.PICKUP, player);
        job.actionCooldown = 1;
    }

    private void finishChest(
        Minecraft mc,
        LocalPlayer player,
        long gameTime,
        ChestJob job,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub,
        String reason
    ) {
        int finalInvCount = countInventoryItem(player, job.itemId);
        int transferred = job.isTake
            ? Math.max(0, finalInvCount - job.initialInvCount)
            : Math.max(0, job.initialInvCount - finalInvCount);
        if (job.openedContainer && mc.gui != null && mc.gui.screen() instanceof AbstractContainerScreen<?>) {
            player.closeContainer();
            job.openedContainer = false;
        }
        activeJob = null;
        resetNavigation();

        String actionName = job.isTake ? "take" : "store";
        JsonObject payload = new JsonObject();
        payload.addProperty("action", actionName);
        payload.addProperty("itemId", job.itemId);
        payload.addProperty("requested", job.count);
        payload.addProperty("transferred", transferred);
        payload.addProperty("inventoryCount", finalInvCount);
        payload.add("pos", posJson(job.pos));
        if (reason != null) {
            payload.addProperty("reason", reason);
        }

        if (transferred <= 0) {
            String code = "inventory_full".equals(reason)
                ? "INVENTORY_FULL"
                : "container_full".equals(reason)
                    ? "CONTAINER_FULL"
                    : "ITEM_NOT_FOUND";
            String msg = "Transferred 0x " + job.itemId + (reason != null ? " (" + reason + ")" : "");
            job.future.complete(failureResult(msg, code, payload));
            return;
        }
        emitGoalCompleted(
            eventBuffer,
            sseHub,
            "chest_transfer",
            (job.isTake ? "Took " : "Stored ") + transferred + "x " + job.itemId,
            BlockClassifier.toBlockPos3i(player.blockPosition()),
            gameTime
        );
        job.future.complete(ToolResult.success(
            (job.isTake ? "Took " : "Stored ") + transferred + "x " + job.itemId,
            payload.toString()
        ));
    }

    private Optional<BodyIntent> tickCraft(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        long gameTime,
        WalkabilityGrid navGrid,
        CraftJob job,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        job.totalTicks++;
        if (job.totalTicks > 560) {
            finishCraft(mc, player, gameTime, job, eventBuffer, sseHub, "timeout");
            return Optional.of(BodyIntent.IDLE);
        }

        if (job.phase == CraftPhase.NAV_AND_OPEN) {
            return tickNavAndOpen(
                mc,
                player,
                level,
                navGrid,
                job,
                job.tablePos,
                "crafting_table_open",
                state -> state.is(Blocks.CRAFTING_TABLE),
                () -> {
                    job.openedContainer = true;
                    job.waitTicks = 0;
                    job.phase = CraftPhase.WAIT_OPEN;
                },
                "Crafting table is no longer present",
                "CRAFTING_TABLE_REQUIRED"
            );
        }

        if (job.phase == CraftPhase.WAIT_OPEN) {
            if (mc.gui.screen() instanceof CraftingScreen screen && screen.getMenu() instanceof CraftingMenu) {
                job.waitTicks++;
                if (job.waitTicks >= CONTAINER_SYNC_WAIT_TICKS) {
                    job.waitTicks = 0;
                    job.phase = CraftPhase.CLEARING_GRID;
                }
                return Optional.of(BodyIntent.IDLE);
            }
            job.waitTicks++;
            if (job.waitTicks > CONTAINER_OPEN_TIMEOUT_TICKS) {
                failJob(mc, job, "Timed out waiting for crafting screen to open", "CONTAINER_OPEN_TIMEOUT", null);
            }
            return Optional.of(BodyIntent.IDLE);
        }

        AbstractContainerMenu menu;
        boolean is3x3;
        if (job.plan.requiresTable()) {
            if (!(mc.gui.screen() instanceof CraftingScreen screen) || !(screen.getMenu() instanceof CraftingMenu cm)) {
                job.openedContainer = false;
                finishCraft(mc, player, gameTime, job, eventBuffer, sseHub, "crafting_screen_closed");
                return Optional.of(BodyIntent.IDLE);
            }
            menu = cm;
            is3x3 = true;
        } else {
            if (player.containerMenu != player.inventoryMenu) {
                failJob(mc, job, "Container opened during 2x2 craft", "CONTAINER_OPEN", null);
                return Optional.of(BodyIntent.IDLE);
            }
            menu = player.inventoryMenu;
            is3x3 = false;
        }

        int gridEnd = is3x3 ? 9 : 4;
        if (job.actionCooldown > 0) {
            job.actionCooldown--;
            return Optional.of(BodyIntent.IDLE);
        }

        switch (job.phase) {
            case CLEARING_GRID -> {
                if (!menu.getCarried().isEmpty()) {
                    returnCarriedToPlayerSide(mc, player, menu, job.lastPickedSourceSlot);
                    job.actionCooldown = 1;
                    return Optional.of(BodyIntent.IDLE);
                }
                for (int slot = 1; slot <= gridEnd; slot++) {
                    if (!menu.getSlot(slot).getItem().isEmpty()) {
                        if (job.gridClearAttempts > 18) {
                            finishCraft(mc, player, gameTime, job, eventBuffer, sseHub, "inventory_full");
                            return Optional.of(BodyIntent.IDLE);
                        }
                        mc.gameMode.handleContainerInput(menu.containerId, slot, 0, ContainerInput.QUICK_MOVE, player);
                        job.gridClearAttempts++;
                        job.actionCooldown = 1;
                        return Optional.of(BodyIntent.IDLE);
                    }
                }
                job.gridClearAttempts = 0;
                job.assignIndex = 0;
                job.phase = CraftPhase.PLACING_INGREDIENTS;
                return Optional.of(BodyIntent.IDLE);
            }
            case PLACING_INGREDIENTS -> {
                List<SlotAssignment> assignments = job.plan.assignments();
                ItemStack carried = menu.getCarried();
                if (job.assignIndex >= assignments.size()) {
                    if (!carried.isEmpty()) {
                        returnCarriedToPlayerSide(mc, player, menu, job.lastPickedSourceSlot);
                        job.actionCooldown = 1;
                        return Optional.of(BodyIntent.IDLE);
                    }
                    job.waitTicks = 0;
                    job.phase = CraftPhase.WAIT_RESULT;
                    return Optional.of(BodyIntent.IDLE);
                }
                SlotAssignment assign = assignments.get(job.assignIndex);
                int gridSlot = is3x3
                    ? (assign.row() * 3 + assign.col() + 1)
                    : (assign.row() * 2 + assign.col() + 1);
                ItemStack existingInGrid = menu.getSlot(gridSlot).getItem();
                int inGridCount = assign.itemId().equals(InventoryOps.itemIdOf(existingInGrid)) ? existingInGrid.getCount() : 0;
                if (inGridCount >= assign.countPerSlot()) {
                    job.assignIndex++;
                    boolean nextUsesSame = job.assignIndex < assignments.size()
                        && assignments.get(job.assignIndex).itemId().equals(assign.itemId());
                    if (!carried.isEmpty() && !nextUsesSame) {
                        returnCarriedToPlayerSide(mc, player, menu, job.lastPickedSourceSlot);
                        job.actionCooldown = 1;
                    }
                    return Optional.of(BodyIntent.IDLE);
                }
                if (!carried.isEmpty() && !assign.itemId().equals(InventoryOps.itemIdOf(carried))) {
                    returnCarriedToPlayerSide(mc, player, menu, job.lastPickedSourceSlot);
                    job.actionCooldown = 1;
                    return Optional.of(BodyIntent.IDLE);
                }
                if (carried.isEmpty()) {
                    int srcSlot = findPlayerInventorySlotInMenu(menu, player.getInventory(), assign.itemId());
                    if (srcSlot < 0) {
                        job.cleanupReason = "missing_ingredients";
                        job.phase = CraftPhase.CLEANUP_AND_FINISH;
                        return Optional.of(BodyIntent.IDLE);
                    }
                    job.lastPickedSourceSlot = srcSlot;
                    mc.gameMode.handleContainerInput(menu.containerId, srcSlot, 0, ContainerInput.PICKUP, player);
                    job.actionCooldown = 1;
                    return Optional.of(BodyIntent.IDLE);
                }
                mc.gameMode.handleContainerInput(menu.containerId, gridSlot, 1, ContainerInput.PICKUP, player);
                job.actionCooldown = 1;
                return Optional.of(BodyIntent.IDLE);
            }
            case WAIT_RESULT -> {
                if (!menu.getCarried().isEmpty()) {
                    returnCarriedToPlayerSide(mc, player, menu, job.lastPickedSourceSlot);
                    job.actionCooldown = 1;
                    return Optional.of(BodyIntent.IDLE);
                }
                job.waitTicks++;
                if (job.waitTicks < CONTAINER_SYNC_WAIT_TICKS) {
                    return Optional.of(BodyIntent.IDLE);
                }
                ItemStack result = menu.getSlot(0).getItem();
                if (result.isEmpty()) {
                    if (job.waitTicks >= RESULT_SYNC_MAX_WAIT_TICKS) {
                        job.cleanupReason = "result_empty";
                        job.phase = CraftPhase.CLEANUP_AND_FINISH;
                    }
                    return Optional.of(BodyIntent.IDLE);
                }
                String resultId = InventoryOps.itemIdOf(result);
                if (!job.plan.recipe().outputItemId().equals(resultId)) {
                    job.cleanupReason = "recipe_mismatch";
                    job.phase = CraftPhase.CLEANUP_AND_FINISH;
                    return Optional.of(BodyIntent.IDLE);
                }
                mc.gameMode.handleContainerInput(menu.containerId, 0, 0, ContainerInput.QUICK_MOVE, player);
                job.craftAttempts++;
                job.waitTicks = 0;
                job.phase = CraftPhase.POST_CRAFT_WAIT;
                job.actionCooldown = 1;
                return Optional.of(BodyIntent.IDLE);
            }
            case POST_CRAFT_WAIT -> {
                job.waitTicks++;
                if (job.waitTicks < CONTAINER_SYNC_WAIT_TICKS) {
                    return Optional.of(BodyIntent.IDLE);
                }
                int crafted = Math.max(0, countInventoryItem(player, job.outputItemId) - job.initialOutputCount);
                if (crafted >= job.targetTotalOutput || job.craftAttempts >= job.maxCraftAttempts) {
                    job.phase = CraftPhase.CLEANUP_AND_FINISH;
                    return Optional.of(BodyIntent.IDLE);
                }
                for (int slot = 1; slot <= gridEnd; slot++) {
                    if (!menu.getSlot(slot).getItem().isEmpty()) {
                        if (job.gridClearAttempts > 18) {
                            job.cleanupReason = "inventory_full";
                            job.phase = CraftPhase.CLEANUP_AND_FINISH;
                            return Optional.of(BodyIntent.IDLE);
                        }
                        mc.gameMode.handleContainerInput(menu.containerId, slot, 0, ContainerInput.QUICK_MOVE, player);
                        job.gridClearAttempts++;
                        job.actionCooldown = 1;
                        return Optional.of(BodyIntent.IDLE);
                    }
                }
                job.gridClearAttempts = 0;
                int stillNeeded = job.targetTotalOutput - crafted;
                CraftPlanResult nextPlan = SurvivalCraftPlanner.plan(job.outputItemId, stillNeeded, countInventoryItems(player));
                if (nextPlan instanceof CraftPlanResult.Ready ready && ready.plan().requiresTable() == job.plan.requiresTable()) {
                    job.plan = ready.plan();
                    job.assignIndex = 0;
                    job.phase = CraftPhase.PLACING_INGREDIENTS;
                } else {
                    job.phase = CraftPhase.CLEANUP_AND_FINISH;
                }
                return Optional.of(BodyIntent.IDLE);
            }
            case CLEANUP_AND_FINISH -> {
                if (!menu.getCarried().isEmpty()) {
                    returnCarriedToPlayerSide(mc, player, menu, job.lastPickedSourceSlot);
                    job.actionCooldown = 1;
                    return Optional.of(BodyIntent.IDLE);
                }
                for (int slot = 1; slot <= gridEnd; slot++) {
                    if (!menu.getSlot(slot).getItem().isEmpty() && job.gridClearAttempts <= 18) {
                        mc.gameMode.handleContainerInput(menu.containerId, slot, 0, ContainerInput.QUICK_MOVE, player);
                        job.gridClearAttempts++;
                        job.actionCooldown = 1;
                        return Optional.of(BodyIntent.IDLE);
                    }
                }
                finishCraft(mc, player, gameTime, job, eventBuffer, sseHub, job.cleanupReason);
                return Optional.of(BodyIntent.IDLE);
            }
            default -> {
                return Optional.of(BodyIntent.IDLE);
            }
        }
    }

    private void finishCraft(
        Minecraft mc,
        LocalPlayer player,
        long gameTime,
        CraftJob job,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub,
        String reason
    ) {
        if (job.openedContainer && mc.gui != null && mc.gui.screen() instanceof CraftingScreen) {
            player.closeContainer();
            job.openedContainer = false;
        }
        int finalInvCount = countInventoryItem(player, job.outputItemId);
        int crafted = Math.max(0, finalInvCount - job.initialOutputCount);
        activeJob = null;
        resetNavigation();

        JsonObject payload = new JsonObject();
        payload.addProperty("itemId", job.outputItemId);
        payload.addProperty("requested", job.requestedCount);
        payload.addProperty("totalOutput", job.targetTotalOutput);
        payload.addProperty("crafted", crafted);
        payload.addProperty("usedTable", job.tablePos != null);
        if (job.tablePos != null) {
            payload.add("tablePos", posJson(job.tablePos));
        }
        payload.addProperty("inventoryCount", finalInvCount);
        if (reason != null) {
            payload.addProperty("reason", reason);
        }

        if (crafted <= 0) {
            String code = "recipe_mismatch".equals(reason)
                ? "RECIPE_MISMATCH"
                : "inventory_full".equals(reason)
                    ? "INVENTORY_FULL"
                    : "CRAFT_FAILED";
            job.future.complete(failureResult("Failed to craft " + job.outputItemId, code, payload));
            return;
        }
        emitGoalCompleted(
            eventBuffer,
            sseHub,
            "craft_item",
            "Crafted " + crafted + "x " + job.outputItemId,
            BlockClassifier.toBlockPos3i(player.blockPosition()),
            gameTime
        );
        job.future.complete(ToolResult.success("Crafted " + crafted + "x " + job.outputItemId, payload.toString()));
    }

    private Optional<BodyIntent> tickNavAndOpen(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        WalkabilityGrid navGrid,
        ActiveJob job,
        BlockPos3i targetPos,
        String auditKind,
        Predicate<BlockState> blockValidator,
        Runnable onOpenSent,
        String missingMsg,
        String missingCode
    ) {
        boolean doorExhausted = false;
        if (pendingDoorPos != null) {
            Optional<BodyIntent> doorIntent = tickOpenDoor(mc, player, level, navGrid);
            if (doorIntent.isPresent()) {
                return doorIntent;
            }
            doorExhausted = true;
        }
        if (level.isOutsideBuildHeight(targetPos.y()) || !level.hasChunk(targetPos.chunkX(), targetPos.chunkZ())) {
            failJob(mc, job, "Target chunk is not loaded", "CHUNK_NOT_LOADED", null);
            return Optional.of(BodyIntent.IDLE);
        }
        BlockPos mcPos = new BlockPos(targetPos.x(), targetPos.y(), targetPos.z());
        if (!blockValidator.test(level.getBlockState(mcPos))) {
            failJob(mc, job, missingMsg, missingCode, null);
            return Optional.of(BodyIntent.IDLE);
        }

        Vec3 targetCenter = centerOf(targetPos);
        LineOfSightChecker.RayCheck los = LineOfSightChecker.checkTarget(
            level,
            player,
            player.getEyePosition(),
            targetPos,
            targetCenter
        );
        double dist = player.getEyePosition().distanceTo(targetCenter);
        if (dist > CONTAINER_REACH_DIST || !los.clear()) {
            aimGate.reset();
            Predicate<BlockPos3i> losPred = c -> LineOfSightChecker.checkTarget(
                level,
                player,
                LineOfSightChecker.eyePosForCandidate(c, false),
                targetPos,
                targetCenter
            ).clear();
            Optional<BodyIntent> move = navigateToReach(
                player,
                navGrid,
                targetPos,
                Set.of(targetPos),
                STAND_REACH_DIST,
                targetCenter,
                losPred
            );
            if (move.isPresent()) {
                return move;
            }
            if (!doorExhausted) {
                BlockPos3i blockingDoor = findBlockingDoorToReach(
                    level,
                    navGrid,
                    resolveStandingTile(player, navGrid),
                    targetPos,
                    Set.of(targetPos),
                    STAND_REACH_DIST,
                    targetCenter,
                    losPred
                );
                if (blockingDoor != null) {
                    queuePendingDoor(blockingDoor);
                    return Optional.of(BodyIntent.IDLE);
                }
            }
            failJob(mc, job, "Target at " + targetPos.toKeyString() + " is unreachable", "UNREACHABLE", null);
            return Optional.of(BodyIntent.IDLE);
        }

        clearPath();
        Direction face = selectVisibleFace(level, player, targetPos);
        Vec3 hitVec = computeClickVec(targetPos, face);
        float[] targetAngles = anglesToward(player, hitVec);
        AimDecision aim = aimGate.update(
            auditKind + ":" + targetPos.toKeyString(),
            player.getYRot(),
            player.getXRot(),
            targetAngles[0],
            targetAngles[1],
            aimConfig,
            true
        );
        if (!aim.shouldAct()) {
            return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
        }

        boolean supportSolid = LineOfSightChecker.isSolidSupport(level, targetPos);
        LineOfSightChecker.RayCheck liveLos = LineOfSightChecker.checkTarget(
            level,
            player,
            player.getEyePosition(),
            targetPos,
            targetCenter
        );
        if (!liveLos.clear()) {
            aimGate.reset();
            return Optional.of(BodyIntent.IDLE);
        }
        logAimAudit(auditKind, targetPos, aim, player, level, targetPos, supportSolid, liveLos);
        mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(hitVec, face, mcPos, false));
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
        onOpenSent.run();
        return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
    }

    private Optional<BodyIntent> tickOpenDoor(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        WalkabilityGrid navGrid
    ) {
        if (pendingDoorPos == null) {
            return Optional.empty();
        }
        if (!isClosedWoodenDoor(level, pendingDoorPos)) {
            clearPendingDoor();
            aimGate.reset();
            clearPath();
            return Optional.of(BodyIntent.IDLE);
        }
        if (pendingDoorWaitTicks > 0) {
            pendingDoorWaitTicks--;
            return Optional.of(BodyIntent.IDLE);
        }
        if (pendingDoorRetries >= MAX_DOOR_OPEN_RETRIES) {
            clearPendingDoor();
            aimGate.reset();
            clearPath();
            return Optional.empty();
        }

        BlockPos3i doorPos = pendingDoorPos;
        Vec3 doorAim = doorAimPoint(level, doorPos);
        LineOfSightChecker.RayCheck los = LineOfSightChecker.checkTarget(
            level,
            player,
            player.getEyePosition(),
            doorPos,
            doorAim
        );
        if (player.getEyePosition().distanceTo(doorAim) > MAX_DOOR_REACH_DIST || !los.clear()) {
            aimGate.reset();
            Predicate<BlockPos3i> losPred = c -> LineOfSightChecker.checkTarget(
                level,
                player,
                LineOfSightChecker.eyePosForCandidate(c, false),
                doorPos,
                doorAim
            ).clear();
            Optional<BodyIntent> move = navigateToReach(
                player,
                navGrid,
                doorPos,
                Set.of(doorPos),
                STAND_REACH_DIST,
                doorAim,
                losPred
            );
            if (move.isPresent()) {
                return move;
            }
            clearPendingDoor();
            aimGate.reset();
            clearPath();
            return Optional.empty();
        }

        clearPath();
        float[] targetAngles = anglesToward(player, doorAim);
        AimDecision aim = aimGate.update(
            "door:" + doorPos.toKeyString(),
            player.getYRot(),
            player.getXRot(),
            targetAngles[0],
            targetAngles[1],
            aimConfig,
            !player.isShiftKeyDown()
        );
        if (!aim.shouldAct()) {
            return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
        }

        LineOfSightChecker.RayCheck liveLos = LineOfSightChecker.checkTarget(
            level,
            player,
            player.getEyePosition(),
            doorPos,
            doorAim
        );
        if (!liveLos.clear()) {
            aimGate.reset();
            return Optional.of(BodyIntent.IDLE);
        }
        BlockHitResult doorHit = level.clip(new ClipContext(
            player.getEyePosition(),
            doorAim,
            ClipContext.Block.OUTLINE,
            ClipContext.Fluid.NONE,
            player
        ));
        Direction face = doorHit.getType() == HitResult.Type.BLOCK
            && doorHit.getBlockPos().getX() == doorPos.x()
            && doorHit.getBlockPos().getY() == doorPos.y()
            && doorHit.getBlockPos().getZ() == doorPos.z()
            ? doorHit.getDirection()
            : selectFaceTowardPlayer(player, doorPos);
        Vec3 hitVec = doorHit.getType() == HitResult.Type.BLOCK ? doorHit.getLocation() : doorAim;
        boolean doorSolid = LineOfSightChecker.isSolidSupport(level, doorPos);
        logAimAudit("door_open", doorPos, aim, player, level, doorPos, doorSolid, liveLos);
        BlockPos mcDoorPos = new BlockPos(doorPos.x(), doorPos.y(), doorPos.z());
        mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(hitVec, face, mcDoorPos, false));
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
        pendingDoorWaitTicks = DOOR_OPEN_WAIT_TICKS;
        pendingDoorRetries++;
        return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
    }

    private Optional<BodyIntent> navigateToReach(
        LocalPlayer player,
        WalkabilityGrid grid,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach,
        Vec3 aimPoint,
        Predicate<BlockPos3i> hasLineOfSight
    ) {
        BlockPos3i playerPos = resolveStandingTile(player, grid);
        if (currentPath.isEmpty() || pathIndex >= currentPath.size() || !target.equals(navGoal)) {
            BlockPos3i standTile = findStandTile(grid, playerPos, target, avoidStandingIn, maxReach, aimPoint, hasLineOfSight);
            if (standTile == null) {
                return Optional.empty();
            }
            PathResult path = findPathWithWaterFallback(grid, playerPos, standTile, player.isInWater());
            if (!(path instanceof PathResult.Found found) || found.path().isEmpty()) {
                return Optional.empty();
            }
            currentPath = new ArrayList<>(found.path());
            pathIndex = currentPath.size() > 1 ? 1 : 0;
            navGoal = target;
            stuckReplans = 0;
            watchdog.resetForNewWaypoint(currentPath.get(pathIndex));
        }
        return followCurrentPath(player, grid, target, avoidStandingIn, maxReach, aimPoint, hasLineOfSight);
    }

    private Optional<BodyIntent> followCurrentPath(
        LocalPlayer player,
        WalkabilityGrid grid,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach,
        Vec3 aimPoint,
        Predicate<BlockPos3i> hasLineOfSight
    ) {
        BlockPos3i playerPos = resolveStandingTile(player, grid);
        while (pathIndex < currentPath.size() - 1 && isWaypointReached(playerPos, currentPath.get(pathIndex), player)) {
            pathIndex++;
            watchdog.reset();
        }
        if (pathIndex >= currentPath.size()) {
            clearPath();
            return Optional.of(BodyIntent.IDLE);
        }

        BlockPos3i wp = currentPath.get(pathIndex);
        if (pathIndex == currentPath.size() - 1
            && Math.hypot((wp.x() + 0.5) - player.getX(), (wp.z() + 0.5) - player.getZ()) <= 0.22
            && Math.abs(wp.y() - player.getY()) <= 0.4) {
            int ticks = ++arrivedIdleTicks;
            clearPath();
            if (ticks > 4) {
                arrivedIdleTicks = 0;
                return Optional.empty();
            }
            return Optional.of(BodyIntent.IDLE);
        }
        arrivedIdleTicks = 0;
        StuckWatchdog.Action action = watchdog.update(playerPos, wp);
        boolean nudge = false;
        if (action == StuckWatchdog.Action.EXHAUSTED || action == StuckWatchdog.Action.REPLAN) {
            stuckReplans++;
            if (stuckReplans > MAX_STUCK_REPLANS) {
                clearPath();
                return Optional.empty();
            }
            nudge = action == StuckWatchdog.Action.REPLAN;
            BlockPos3i standTile = findStandTile(grid, playerPos, target, avoidStandingIn, maxReach, aimPoint, hasLineOfSight);
            if (standTile == null) {
                clearPath();
                return Optional.empty();
            }
            PathResult replanned = findPathWithWaterFallback(grid, playerPos, standTile, player.isInWater());
            if (!(replanned instanceof PathResult.Found found) || found.path().isEmpty()) {
                clearPath();
                return Optional.empty();
            }
            currentPath = new ArrayList<>(found.path());
            pathIndex = currentPath.size() > 1 ? 1 : 0;
            wp = currentPath.get(pathIndex);
            watchdog.resetForNewWaypoint(wp);
        }

        float[] look = anglesToward(player, new Vec3(wp.x() + 0.5, wp.y(), wp.z() + 0.5));
        double wpHoriz = Math.hypot((wp.x() + 0.5) - player.getX(), (wp.z() + 0.5) - player.getZ());
        boolean jump = nudge || (wp.y() > playerPos.y() && player.getY() < wp.y() - 0.1 && wpHoriz <= 1.3) || player.isInWater();
        boolean left = false;
        boolean right = false;
        if (nudge) {
            if ((nudgeToggle++ & 1) == 0) {
                left = true;
            } else {
                right = true;
            }
        }
        return Optional.of(new BodyIntent(true, false, left, right, jump, false, false, false, null, null, look[0], look[1], false));
    }

    private BlockPos3i findBlockingDoorToReach(
        ClientLevel level,
        WalkabilityGrid baseGrid,
        BlockPos3i playerPos,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach,
        Vec3 aimPoint,
        Predicate<BlockPos3i> hasLineOfSight
    ) {
        Predicate<BlockPos3i> closedWoodenDoor = pos -> isClosedWoodenDoor(level, pos);
        WalkabilityGrid overlay = pos -> closedWoodenDoor.test(pos) ? CellCondition.AIR : baseGrid.cellAt(pos);
        BlockPos3i standTile = findStandTile(overlay, playerPos, target, avoidStandingIn, maxReach, aimPoint, hasLineOfSight);
        if (standTile == null) {
            return null;
        }
        return DoorTraversal.findFirstBlockingDoor(pathfinder, baseGrid, pathingConstraints, playerPos, standTile, closedWoodenDoor)
            .orElse(null);
    }

    private BlockPos3i findStandTile(
        WalkabilityGrid grid,
        BlockPos3i playerPos,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach,
        Vec3 aimPoint,
        Predicate<BlockPos3i> hasLineOfSight
    ) {
        return StandTileSelector.select(
            grid,
            playerPos,
            target,
            avoidStandingIn,
            maxReach,
            null,
            aimPoint.x,
            aimPoint.y,
            aimPoint.z,
            hasLineOfSight,
            candidate -> findPathWithWaterFallback(grid, playerPos, candidate, false) instanceof PathResult.Found,
            FACING_YAW_TOLERANCE,
            MAX_STAND_CANDIDATE_PROBES
        );
    }

    private PathResult findPathWithWaterFallback(
        WalkabilityGrid grid,
        BlockPos3i start,
        BlockPos3i goal,
        boolean inWater
    ) {
        if (inWater || pathingConstraints.allowWater()) {
            return pathfinder.findPath(grid, start, goal, withAllowWater(pathingConstraints));
        }
        PathResult landOnly = pathfinder.findPath(grid, start, goal, pathingConstraints);
        if (landOnly instanceof PathResult.Found) {
            return landOnly;
        }
        return pathfinder.findPath(grid, start, goal, withAllowWater(pathingConstraints));
    }

    private void failJob(Minecraft mc, ActiveJob job, String message, String errorCode, JsonObject data) {
        LocalPlayer player = mc != null ? mc.player : null;
        if (player != null && mc.gameMode != null && !player.containerMenu.getCarried().isEmpty()) {
            returnCarriedItemSafely(mc, player, player.containerMenu, job.lastPickedSourceSlot, true);
        }
        if (player != null && job.openedContainer && mc.gui != null && mc.gui.screen() instanceof AbstractContainerScreen<?>) {
            player.closeContainer();
            job.openedContainer = false;
        }
        activeJob = null;
        resetNavigation();
        job.future.complete(failureResult(message, errorCode, data));
    }

    private void resetNavigation() {
        aimGate.reset();
        clearPath();
        clearPendingDoor();
    }

    private void clearPath() {
        currentPath.clear();
        pathIndex = 0;
        navGoal = null;
        stuckReplans = 0;
        arrivedIdleTicks = 0;
        watchdog.reset();
    }

    private void queuePendingDoor(BlockPos3i doorPos) {
        pendingDoorPos = doorPos;
        pendingDoorWaitTicks = 0;
        pendingDoorRetries = 0;
        aimGate.reset();
        clearPath();
    }

    private void clearPendingDoor() {
        pendingDoorPos = null;
        pendingDoorWaitTicks = 0;
        pendingDoorRetries = 0;
    }

    private static void returnCarriedToPlayerSide(
        Minecraft mc,
        LocalPlayer player,
        AbstractContainerMenu menu,
        int preferredSlot
    ) {
        returnCarriedItemSafely(mc, player, menu, preferredSlot, true);
    }

    private static void returnCarriedItemSafely(
        Minecraft mc,
        LocalPlayer player,
        AbstractContainerMenu menu,
        int preferredSlot,
        boolean preferPlayerInventory
    ) {
        ItemStack carried = menu.getCarried();
        if (carried.isEmpty()) {
            return;
        }
        Inventory inv = player.getInventory();
        if (preferredSlot >= 0 && preferredSlot < menu.slots.size()) {
            Slot slot = menu.getSlot(preferredSlot);
            boolean slotMatchesSide = preferPlayerInventory ? slot.container == inv : slot.container != inv;
            if (slotMatchesSide && canAcceptOne(slot, carried)) {
                mc.gameMode.handleContainerInput(menu.containerId, preferredSlot, 0, ContainerInput.PICKUP, player);
                if (menu.getCarried().isEmpty()) {
                    return;
                }
            }
        }
        int fallback = findDestinationSlot(menu, inv, preferPlayerInventory, menu.getCarried());
        if (fallback >= 0) {
            mc.gameMode.handleContainerInput(menu.containerId, fallback, 0, ContainerInput.PICKUP, player);
        }
    }

    private static int findTransferSourceSlot(
        AbstractContainerMenu menu,
        Inventory inv,
        boolean fromContainer,
        String itemId
    ) {
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (slot == null) {
                continue;
            }
            boolean isPlayerSlot = slot.container == inv;
            if (fromContainer == isPlayerSlot) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty() && itemId.equals(InventoryOps.itemIdOf(stack))) {
                return i;
            }
        }
        return -1;
    }

    private static int findDestinationSlot(
        AbstractContainerMenu menu,
        Inventory inv,
        boolean toPlayerInventory,
        ItemStack carriedOrSource
    ) {
        int firstEmpty = -1;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (slot == null) {
                continue;
            }
            if ((slot.container == inv) != toPlayerInventory) {
                continue;
            }
            ItemStack existing = slot.getItem();
            if (existing.isEmpty()) {
                if (firstEmpty < 0 && slot.mayPlace(carriedOrSource)) {
                    firstEmpty = i;
                }
            } else if (ItemStack.isSameItemSameComponents(existing, carriedOrSource)
                && existing.getCount() < Math.min(existing.getMaxStackSize(), slot.getMaxStackSize(carriedOrSource))) {
                return i;
            }
        }
        return firstEmpty;
    }

    private static boolean canAcceptOne(Slot slot, ItemStack carried) {
        if (slot == null || carried.isEmpty()) {
            return false;
        }
        ItemStack existing = slot.getItem();
        if (existing.isEmpty()) {
            return slot.mayPlace(carried);
        }
        return ItemStack.isSameItemSameComponents(existing, carried)
            && existing.getCount() < Math.min(existing.getMaxStackSize(), slot.getMaxStackSize(carried));
    }

    private static int findPlayerInventorySlotInMenu(AbstractContainerMenu menu, Inventory inv, String itemId) {
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (slot == null || slot.container != inv) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty() && itemId.equals(InventoryOps.itemIdOf(stack))) {
                return i;
            }
        }
        return -1;
    }

    private static int findInventorySlotForThrow(LocalPlayer player, String itemId) {
        Inventory inv = player.getInventory();
        int hotbarSize = Inventory.getSelectionSize();
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        for (int i = hotbarSize; i < limit; i++) {
            if (itemId.equals(InventoryOps.itemIdOf(inv.getItem(i)))) {
                return i;
            }
        }
        for (int i = 0; i < hotbarSize; i++) {
            if (itemId.equals(InventoryOps.itemIdOf(inv.getItem(i)))) {
                return i;
            }
        }
        return -1;
    }

    private static int countInventoryItem(LocalPlayer player, String itemId) {
        Inventory inv = player.getInventory();
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        int total = 0;
        for (int i = 0; i < limit; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && itemId.equals(InventoryOps.itemIdOf(stack))) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static Map<String, Integer> countInventoryItems(LocalPlayer player) {
        Inventory inv = player.getInventory();
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        Map<String, Integer> counts = new TreeMap<>();
        for (int i = 0; i < limit; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty()) {
                counts.merge(InventoryOps.itemIdOf(stack), stack.getCount(), Integer::sum);
            }
        }
        return counts;
    }

    private static int countPlanks(Map<String, Integer> invCounts) {
        int total = 0;
        for (Map.Entry<String, Integer> entry : invCounts.entrySet()) {
            if (CraftIngredient.PLANKS_ITEMS.contains(entry.getKey())) {
                total += entry.getValue();
            }
        }
        return total;
    }

    private static BlockPos3i findCraftingTable(
        ClientLevel level,
        SpatialMemoryStore spatialStore,
        DimensionId dimension,
        BlockPos3i playerPos
    ) {
        BlockPos3i best = null;
        long bestDistSq = Long.MAX_VALUE;

        if (spatialStore != null) {
            long maxDistSq = (long) TABLE_SPATIAL_RADIUS * TABLE_SPATIAL_RADIUS;
            List<SpatialCell> cells = spatialStore.queryArea(dimension, playerPos, TABLE_SPATIAL_RADIUS, null);
            for (SpatialCell cell : cells) {
                for (InteractableRecord record : cell.interactables().values()) {
                    if (record.kind() != InteractableKind.CRAFTING_TABLE) {
                        continue;
                    }
                    long distSq = playerPos.distanceSquared(record.pos());
                    if (distSq > maxDistSq || distSq >= bestDistSq) {
                        continue;
                    }
                    BlockPos mcPos = new BlockPos(record.pos().x(), record.pos().y(), record.pos().z());
                    if (level.hasChunk(record.pos().chunkX(), record.pos().chunkZ())
                        && !level.getBlockState(mcPos).is(Blocks.CRAFTING_TABLE)) {
                        continue;
                    }
                    best = record.pos();
                    bestDistSq = distSq;
                }
            }
        }

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dy = -TABLE_LOCAL_SCAN_VERTICAL; dy <= TABLE_LOCAL_SCAN_VERTICAL; dy++) {
            int y = playerPos.y() + dy;
            if (level.isOutsideBuildHeight(y)) {
                continue;
            }
            for (int dx = -TABLE_LOCAL_SCAN_RADIUS; dx <= TABLE_LOCAL_SCAN_RADIUS; dx++) {
                int x = playerPos.x() + dx;
                for (int dz = -TABLE_LOCAL_SCAN_RADIUS; dz <= TABLE_LOCAL_SCAN_RADIUS; dz++) {
                    int z = playerPos.z() + dz;
                    long distSq = (long) dx * dx + (long) dy * dy + (long) dz * dz;
                    if (distSq >= bestDistSq || !level.hasChunk(x >> 4, z >> 4)) {
                        continue;
                    }
                    cursor.set(x, y, z);
                    if (level.getBlockState(cursor).is(Blocks.CRAFTING_TABLE)) {
                        best = new BlockPos3i(x, y, z);
                        bestDistSq = distSq;
                    }
                }
            }
        }
        return best;
    }

    private static AbstractClientPlayer findTargetPlayer(ClientLevel level, LocalPlayer self, String query) {
        for (AbstractClientPlayer candidate : level.players()) {
            if (candidate == null || candidate == self || !candidate.isAlive()) {
                continue;
            }
            if (candidate.getStringUUID().equalsIgnoreCase(query)
                || candidate.getGameProfile().name().equalsIgnoreCase(query)) {
                return candidate;
            }
        }
        return null;
    }

    private static AbstractClientPlayer findTargetPlayerByUuid(ClientLevel level, LocalPlayer self, UUID uuid) {
        for (AbstractClientPlayer candidate : level.players()) {
            if (candidate == null || candidate == self || !candidate.isAlive()) {
                continue;
            }
            if (uuid.equals(candidate.getUUID())) {
                return candidate;
            }
        }
        return null;
    }

    private static LineOfSightChecker.RayCheck checkEntityClearRay(
        ClientLevel level,
        LocalPlayer player,
        Vec3 eyePos,
        Vec3 aimPoint
    ) {
        BlockHitResult hit = level.clip(new ClipContext(
            eyePos,
            aimPoint,
            ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE,
            player
        ));
        if (hit.getType() == HitResult.Type.BLOCK) {
            return LineOfSightChecker.RayCheck.blocked(BlockClassifier.lookupBlockId(level.getBlockState(hit.getBlockPos())));
        }
        return LineOfSightChecker.RayCheck.CLEAR;
    }

    private static boolean isTransferContainer(InteractableKind kind) {
        return kind == InteractableKind.CHEST
            || kind == InteractableKind.BARREL
            || kind == InteractableKind.SHULKER_BOX;
    }

    private static WalkabilityGrid withOpenDoorsPassable(ClientLevel level, WalkabilityGrid baseGrid) {
        return pos -> isOpenWoodenDoor(level, pos) ? CellCondition.AIR : baseGrid.cellAt(pos);
    }

    private static boolean isClosedWoodenDoor(ClientLevel level, BlockPos3i pos) {
        if (level.isOutsideBuildHeight(pos.y()) || !level.hasChunk(pos.chunkX(), pos.chunkZ())) {
            return false;
        }
        BlockState state = level.getBlockState(new BlockPos(pos.x(), pos.y(), pos.z()));
        return state.getBlock() instanceof DoorBlock door
            && door.type().canOpenByHand()
            && !door.isOpen(state);
    }

    private static boolean isOpenWoodenDoor(ClientLevel level, BlockPos3i pos) {
        if (level.isOutsideBuildHeight(pos.y()) || !level.hasChunk(pos.chunkX(), pos.chunkZ())) {
            return false;
        }
        BlockState state = level.getBlockState(new BlockPos(pos.x(), pos.y(), pos.z()));
        return state.getBlock() instanceof DoorBlock door
            && door.type().canOpenByHand()
            && door.isOpen(state);
    }

    private static Vec3 doorAimPoint(ClientLevel level, BlockPos3i doorPos) {
        if (!level.isOutsideBuildHeight(doorPos.y()) && level.hasChunk(doorPos.chunkX(), doorPos.chunkZ())) {
            BlockPos mcPos = new BlockPos(doorPos.x(), doorPos.y(), doorPos.z());
            VoxelShape shape = level.getBlockState(mcPos).getShape(level, mcPos);
            if (!shape.isEmpty()) {
                return shape.bounds().getCenter().add(doorPos.x(), doorPos.y(), doorPos.z());
            }
        }
        return centerOf(doorPos);
    }

    private static BlockPos3i resolveStandingTile(LocalPlayer player, WalkabilityGrid grid) {
        BlockPos3i raw = BlockClassifier.toBlockPos3i(player.blockPosition());
        if (grid.isStandable(raw.add(0, -1, 0))
            && grid.isPassable(raw)
            && grid.isPassable(raw.add(0, 1, 0))) {
            return raw;
        }
        int footY = (int) Math.floor(player.getY() + 0.01);
        double px = player.getX();
        double pz = player.getZ();
        double r = 0.29;
        double[][] corners = {
            {px - r, pz - r},
            {px - r, pz + r},
            {px + r, pz - r},
            {px + r, pz + r}
        };
        BlockPos3i best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (double[] c : corners) {
            BlockPos3i cand = new BlockPos3i((int) Math.floor(c[0]), footY, (int) Math.floor(c[1]));
            if (!grid.isStandable(cand.add(0, -1, 0))
                || !grid.isPassable(cand)
                || !grid.isPassable(cand.add(0, 1, 0))) {
                continue;
            }
            double dx = (cand.x() + 0.5) - px;
            double dz = (cand.z() + 0.5) - pz;
            double dSq = dx * dx + dz * dz;
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = cand;
            }
        }
        return best != null ? best : raw;
    }

    private static PathingConstraints withAllowWater(PathingConstraints base) {
        return base.allowWater()
            ? base
            : new PathingConstraints(base.maxSafeDrop(), base.maxNodesExpanded(), true, base.avoidHazards());
    }

    private static boolean isWaypointReached(BlockPos3i playerPos, BlockPos3i wp, LocalPlayer player) {
        if (playerPos.equals(wp)) {
            return true;
        }
        double dx = (wp.x() + 0.5) - player.getX();
        double dz = (wp.z() + 0.5) - player.getZ();
        double dy = wp.y() - player.getY();
        return Math.hypot(dx, dz) <= INTERMEDIATE_HORIZ_TOLERANCE && Math.abs(dy) <= INTERMEDIATE_VERT_TOLERANCE;
    }

    private static Direction selectVisibleFace(ClientLevel level, LocalPlayer player, BlockPos3i target) {
        Direction preferred = selectFaceTowardPlayer(player, target);
        Vec3 eyePos = player.getEyePosition();
        if (LineOfSightChecker.checkTarget(level, player, eyePos, target, computeClickVec(target, preferred)).clear()) {
            return preferred;
        }
        for (Direction face : Direction.values()) {
            if (LineOfSightChecker.checkTarget(level, player, eyePos, target, computeClickVec(target, face)).clear()) {
                return face;
            }
        }
        return preferred;
    }

    private static Direction selectFaceTowardPlayer(LocalPlayer player, BlockPos3i target) {
        Vec3 eye = player.getEyePosition();
        double dx = eye.x - (target.x() + 0.5);
        double dy = eye.y - (target.y() + 0.5);
        double dz = eye.z - (target.z() + 0.5);
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        if (ay >= ax && ay >= az) {
            return dy >= 0.0 ? Direction.UP : Direction.DOWN;
        }
        if (ax >= az) {
            return dx >= 0.0 ? Direction.EAST : Direction.WEST;
        }
        return dz >= 0.0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static Vec3 computeClickVec(BlockPos3i pos, Direction face) {
        double x = pos.x();
        double y = pos.y();
        double z = pos.z();
        return switch (face) {
            case UP -> new Vec3(x + 0.5, y + 1.0, z + 0.5);
            case DOWN -> new Vec3(x + 0.5, y, z + 0.5);
            case NORTH -> new Vec3(x + 0.5, y + 0.5, z);
            case SOUTH -> new Vec3(x + 0.5, y + 0.5, z + 1.0);
            case WEST -> new Vec3(x, y + 0.5, z + 0.5);
            case EAST -> new Vec3(x + 1.0, y + 0.5, z + 0.5);
        };
    }

    private static Vec3 centerOf(BlockPos3i pos) {
        return new Vec3(pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5);
    }

    private static float[] anglesToward(LocalPlayer player, Vec3 target) {
        Vec3 eye = player.getEyePosition();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        float yaw = SmoothLookController.yawToward(dx, dz);
        float pitch = SmoothLookController.pitchToward(dx, dy, dz);
        return new float[]{yaw, pitch};
    }

    private static BodyIntent aimIntent(float yaw, float pitch, Integer hotbarSlot, boolean sneak) {
        return new BodyIntent(false, false, false, false, false, sneak, false, false, hotbarSlot, null, yaw, pitch, false);
    }

    private static void logAimAudit(
        String kind,
        BlockPos3i target,
        AimDecision aim,
        LocalPlayer player,
        ClientLevel level,
        BlockPos3i supportPos,
        boolean supportSolid,
        LineOfSightChecker.RayCheck los
    ) {
        LOGGER.info(
            "AIM_AUDIT kind={} target={} yawErr={} pitchErr={} settleTicks={} sneak={} supportBlock={} supportSolid={} losClear={} occluderBlock={}",
            kind,
            target.toKeyString(),
            String.format(Locale.ROOT, "%.2f", aim.yawErrorDegrees()),
            String.format(Locale.ROOT, "%.2f", aim.pitchErrorDegrees()),
            aim.settledTicks(),
            player.isShiftKeyDown(),
            LineOfSightChecker.blockIdAt(level, supportPos),
            supportSolid,
            los.clear(),
            los.occluderBlock()
        );
    }

    private static void emitGoalCompleted(
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub,
        String goalType,
        String summary,
        BlockPos3i pos,
        long gameTime
    ) {
        if (eventBuffer != null && sseHub != null) {
            WorldEvent.GoalCompleted event = new WorldEvent.GoalCompleted(goalType, summary, pos, gameTime);
            eventBuffer.push(event);
            sseHub.publish(event);
        }
    }

    private static JsonObject posJson(BlockPos3i pos) {
        JsonObject obj = new JsonObject();
        obj.addProperty("x", pos.x());
        obj.addProperty("y", pos.y());
        obj.addProperty("z", pos.z());
        return obj;
    }

    private static ToolResult failureResult(String message, String errorCode, JsonObject data) {
        return data == null
            ? ToolResult.failure(message, errorCode)
            : new ToolResult(false, message, data.toString(), errorCode);
    }

    private static CompletableFuture<ToolResult> failedFuture(String message, String errorCode) {
        return CompletableFuture.completedFuture(ToolResult.failure(message, errorCode));
    }

    private static CompletableFuture<ToolResult> failedFuture(String message, String errorCode, JsonObject data) {
        return CompletableFuture.completedFuture(failureResult(message, errorCode, data));
    }

    private enum ChestPhase {
        NAV_AND_OPEN,
        WAIT_OPEN,
        TRANSFERRING,
        POST_WAIT
    }

    private enum PartialState {
        NONE,
        PLACING_ONE,
        RETURNING_LEFTOVER
    }

    private enum CraftPhase {
        NAV_AND_OPEN,
        WAIT_OPEN,
        CLEARING_GRID,
        PLACING_INGREDIENTS,
        WAIT_RESULT,
        POST_CRAFT_WAIT,
        CLEANUP_AND_FINISH
    }

    private sealed abstract static class ActiveJob permits DropJob, ChestJob, CraftJob {
        final CompletableFuture<ToolResult> future = new CompletableFuture<>();
        boolean openedContainer;
        int lastPickedSourceSlot = -1;
        int totalTicks;
    }

    private static final class DropJob extends ActiveJob {
        final String itemId;
        final int requested;
        final int targetDrop;
        final int initialAvailable;
        final UUID targetPlayerId;
        final String towardPlayerName;
        boolean aiming = true;
        boolean postThrowWait;
        int clicksIssued;

        DropJob(
            String itemId,
            int requested,
            int targetDrop,
            int initialAvailable,
            UUID targetPlayerId,
            String towardPlayerName
        ) {
            this.itemId = itemId;
            this.requested = requested;
            this.targetDrop = targetDrop;
            this.initialAvailable = initialAvailable;
            this.targetPlayerId = targetPlayerId;
            this.towardPlayerName = towardPlayerName;
        }
    }

    private static final class ChestJob extends ActiveJob {
        final BlockPos3i pos;
        final InteractableKind kind;
        final String blockId;
        final boolean isTake;
        final String itemId;
        final int count;
        final int initialInvCount;
        ChestPhase phase = ChestPhase.NAV_AND_OPEN;
        int waitTicks;
        int actionCooldown;
        PartialState partialState = PartialState.NONE;
        int partialSourceSlot = -1;
        int partialDestSlot = -1;
        int partialRemaining;
        int lastQuickMoveSlot = -1;
        int lastQuickMoveInvCount = -1;
        int lastQuickMoveAttempts;
        String blockedReason;

        ChestJob(
            BlockPos3i pos,
            InteractableKind kind,
            String blockId,
            boolean isTake,
            String itemId,
            int count,
            int initialInvCount
        ) {
            this.pos = pos;
            this.kind = kind;
            this.blockId = blockId;
            this.isTake = isTake;
            this.itemId = itemId;
            this.count = count;
            this.initialInvCount = initialInvCount;
        }
    }

    private static final class CraftJob extends ActiveJob {
        CraftPlan plan;
        final String outputItemId;
        final int requestedCount;
        final int targetTotalOutput;
        final int initialOutputCount;
        final int maxCraftAttempts;
        final BlockPos3i tablePos;
        CraftPhase phase;
        int waitTicks;
        int actionCooldown;
        int assignIndex;
        int craftAttempts;
        int gridClearAttempts;
        String cleanupReason;

        CraftJob(
            CraftPlan plan,
            int requestedCount,
            int targetTotalOutput,
            int initialOutputCount,
            BlockPos3i tablePos
        ) {
            this.plan = plan;
            this.outputItemId = plan.recipe().outputItemId();
            this.requestedCount = requestedCount;
            this.targetTotalOutput = targetTotalOutput;
            this.initialOutputCount = initialOutputCount;
            this.maxCraftAttempts = plan.craftsNeeded() + 2;
            this.tablePos = tablePos;
            this.phase = tablePos != null ? CraftPhase.NAV_AND_OPEN : CraftPhase.CLEARING_GRID;
        }
    }
}
