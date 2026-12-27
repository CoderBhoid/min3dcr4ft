package dev.mine3d.adapter;

import com.google.gson.JsonObject;
import dev.mine3d.body.AimActionGate;
import dev.mine3d.body.AimConfig;
import dev.mine3d.body.AimDecision;
import dev.mine3d.body.BodyIntent;
import dev.mine3d.body.NativeAStarPathfinder;
import dev.mine3d.body.PathResult;
import dev.mine3d.body.PathingConstraints;
import dev.mine3d.body.SmoothLookController;
import dev.mine3d.body.StuckWatchdog;
import dev.mine3d.body.WalkabilityGrid;
import dev.mine3d.bridge.mcp.SseEventHub;
import dev.mine3d.bridge.runtime.BuildProgressSnapshot;
import dev.mine3d.bridge.spi.ToolResult;
import dev.mine3d.builder.BlockStateSpec;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.Face;
import dev.mine3d.builder.MaterialManifest;
import dev.mine3d.builder.PlacementStep;
import dev.mine3d.builder.SolveResult;
import dev.mine3d.builder.SupportOrderSolver;
import dev.mine3d.builder.survival.SurvivalBuildPhase;
import dev.mine3d.builder.survival.SurvivalBuildPlanner;
import dev.mine3d.builder.survival.SurvivalBuildRecord;
import dev.mine3d.builder.survival.SurvivalBuildStore;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EphemeralEventBuffer;
import dev.mine3d.spatial.InteractableKind;
import dev.mine3d.spatial.InteractableRecord;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SpatialMemoryStore;
import dev.mine3d.spatial.WorldEvent;
import dev.mine3d.spatial.WorldId;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class SurvivalBuildExecutor {
    public static final int MAX_PLACEMENT_RETRIES = 3;
    public static final double MAX_REACH_DIST = 4.45;
    public static final int CHECKPOINT_INTERVAL_STEPS = 20;
    public static final int VERIFY_WAIT_TICKS = 8;

    private static final Logger LOGGER = LoggerFactory.getLogger(Mine3DMod.MOD_ID + "-survival-build");
    private static final String MODE_SURVIVAL = "survival";
    private static final List<String> SCAFFOLD_ITEMS = List.of(
        "minecraft:dirt",
        "minecraft:cobblestone",
        "minecraft:cobbled_deepslate",
        "minecraft:oak_planks",
        "minecraft:spruce_planks",
        "minecraft:stone"
    );
    private static final int CONTAINER_SEARCH_RADIUS = 48;
    private static final double CONTAINER_REACH_DIST = 4.0;
    private static final double STAND_REACH_DIST = 4.2;
    private static final int CONTAINER_SYNC_WAIT_TICKS = 2;
    private static final int CONTAINER_OPEN_TIMEOUT_TICKS = 40;
    private static final float FACING_YAW_TOLERANCE = 30.0f;
    private static final double INTERMEDIATE_HORIZ_TOLERANCE = 0.75;
    private static final double INTERMEDIATE_VERT_TOLERANCE = 1.5;
    private static final int MAX_STUCK_REPLANS = 3;
    private static final int MAX_BREAK_TICKS = 400;
    private static final int MAX_STAND_CANDIDATE_PROBES = 32;

    private final SurvivalBuildStore store;
    private final SpatialCapturePipeline capturePipeline;
    private final ContainerSyncTracker containerTracker;
    private final AimConfig aimConfig;
    private final AimActionGate aimGate = new AimActionGate();
    private final BlockClassifier classifier = new BlockClassifier();
    private final NativeAStarPathfinder pathfinder = new NativeAStarPathfinder();
    private final PathingConstraints pathingConstraints = PathingConstraints.defaults();
    private final StuckWatchdog watchdog = StuckWatchdog.defaults();
    private final AtomicLong jobSequence = new AtomicLong();
    private final AtomicReference<BuildProgressSnapshot> snapshotRef = new AtomicReference<>();

    private volatile boolean active;
    private String jobId;
    private String blueprintId;
    private WorldId worldId;
    private DimensionId dimension;
    private BlockPos3i anchor;
    private Blueprint blueprint;
    private List<PlacementStep> steps = List.of();
    private Map<BlockPos3i, BlockStateSpec> expectedByPos = Map.of();
    private Set<BlockPos3i> realBlueprintPositions = Set.of();
    private List<BlockPos3i> scaffoldTargets = List.of();
    private List<BlockPos3i> teardownOrder = List.of();
    private Set<BlockPos3i> scaffoldPlaced = new TreeSet<>(Blueprint.POS_ORDER);
    private Map<Integer, Integer> retriesByStep = new TreeMap<>();
    private Map<String, Integer> missingMaterials = new TreeMap<>();
    private Set<CellKey> affectedCells = Set.of();
    private int stepCursor;
    private int scaffoldTeardownCursor;
    private int failedStepsCount;
    private SurvivalBuildPhase phase;
    private String lastError;
    private long elapsedTicks;

    private List<BlockPos3i> currentPath = new ArrayList<>();
    private int pathIndex;
    private BlockPos3i navGoal;
    private int stuckReplans;
    private int nudgeToggle;

    private boolean awaitingVerify;
    private int verifyWaitTicks;
    private BlockPos3i activeScaffoldTarget;
    private ScaffoldSupport activeScaffoldSupport;
    private boolean wrongBlockBreakPending;
    private int yawAlignAttemptedStep = -1;
    private boolean breakingActive;
    private BlockPos3i breakingTarget;
    private int breakingTicks;

    private BlockPos3i restockContainerPos;
    private InteractableKind restockContainerKind;
    private String restockContainerBlockId;
    private boolean openedContainerByBuilder;
    private boolean restockInteractSent;
    private int containerWaitTicks;
    private final Set<BlockPos3i> triedContainers = new HashSet<>();
    private final Map<String, Integer> restockTargetCounts = new TreeMap<>();

    public SurvivalBuildExecutor(
        Path buildsDir,
        SpatialCapturePipeline capturePipeline,
        ContainerSyncTracker containerTracker,
        AimConfig aimConfig
    ) {
        this.store = new SurvivalBuildStore(Objects.requireNonNull(buildsDir, "buildsDir"));
        this.capturePipeline = capturePipeline;
        this.containerTracker = containerTracker;
        this.aimConfig = Objects.requireNonNull(aimConfig, "aimConfig");
    }

    public boolean hasActiveBuild() {
        return active;
    }

    public Optional<BuildProgressSnapshot> progress() {
        return Optional.ofNullable(snapshotRef.get());
    }

    public Optional<String> savedBuildSummary(WorldId id) {
        if (id == null) {
            return Optional.empty();
        }
        try {
            return store.load(id)
                .filter(rec -> rec.phase() != SurvivalBuildPhase.COMPLETED && rec.phase() != SurvivalBuildPhase.CANCELLED)
                .map(rec -> rec.blueprintId() + " (" + rec.jobId() + ", phase=" + rec.phase().name() + ", step=" + rec.stepCursor() + ")");
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Failed to inspect saved survival build for {}: {}", id.value(), e.getMessage());
            return Optional.empty();
        }
    }

    public ToolResult start(
        Minecraft mc,
        WorldId worldId,
        DimensionId dimension,
        Blueprint blueprint,
        BlockPos3i anchor
    ) {
        Objects.requireNonNull(mc, "mc");
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(anchor, "anchor");
        if (mc.player == null || mc.level == null) {
            return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
        }
        if (active) {
            return ToolResult.failure("A survival build is already in progress", "BUILD_IN_PROGRESS");
        }

        SolveResult solved = new SupportOrderSolver().solve(blueprint);
        BlockPos3i min = blueprint.bounds().min();
        BlockPos3i offset = anchor.add(-min.x(), -min.y(), -min.z());
        List<PlacementStep> translatedSteps = SurvivalBuildPlanner.translateSteps(solved.steps(), offset);
        List<BlockPos3i> translatedScaffolds = SurvivalBuildPlanner.translatePositions(solved.scaffoldPositions(), offset);
        Map<BlockPos3i, BlockStateSpec> expected = buildExpectedMap(translatedSteps);
        int initialCursor = nextPendingStepIndex(mc.level, translatedSteps, 0, expected);

        String newJobId = "survival-" + jobSequence.incrementAndGet();
        String initialError = solved.unresolvablePositions().isEmpty()
            ? null
            : "Blueprint has " + solved.unresolvablePositions().size() + " unresolvable block(s)";

        SurvivalBuildRecord record = new SurvivalBuildRecord(
            newJobId,
            blueprint.id(),
            worldId,
            dimension,
            anchor,
            blueprint,
            initialCursor,
            Set.of(),
            0,
            Map.of(),
            SurvivalBuildPhase.PLANNING,
            initialError,
            Map.of(),
            0L
        );

        try {
            store.save(record);
        } catch (IOException e) {
            return ToolResult.failure("Failed to save survival build state: " + e.getMessage(), "SAVE_FAILED");
        }

        installState(record, translatedSteps, translatedScaffolds, expected, true);

        JsonObject payload = new JsonObject();
        payload.addProperty("jobId", newJobId);
        payload.addProperty("blueprintId", blueprint.id());
        payload.addProperty("state", SurvivalBuildPhase.PLANNING.name());
        payload.addProperty("totalSteps", translatedSteps.size());
        payload.addProperty("scaffoldCount", translatedScaffolds.size());
        JsonObject anchorJson = new JsonObject();
        anchorJson.addProperty("x", anchor.x());
        anchorJson.addProperty("y", anchor.y());
        anchorJson.addProperty("z", anchor.z());
        payload.add("anchor", anchorJson);
        if (!solved.unresolvablePositions().isEmpty()) {
            payload.addProperty("unresolvableCount", solved.unresolvablePositions().size());
        }
        return ToolResult.success("Survival build started", payload.toString());
    }

    public ToolResult resume(Minecraft mc, WorldId worldId) {
        Objects.requireNonNull(mc, "mc");
        Objects.requireNonNull(worldId, "worldId");
        if (mc.player == null || mc.level == null) {
            return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
        }
        if (active) {
            return ToolResult.failure("A survival build is already in progress", "BUILD_IN_PROGRESS");
        }

        Optional<SurvivalBuildRecord> loadedOpt;
        try {
            loadedOpt = store.load(worldId);
        } catch (IOException | RuntimeException e) {
            return ToolResult.failure("Failed to load survival build: " + e.getMessage(), "LOAD_FAILED");
        }
        if (loadedOpt.isEmpty()) {
            return ToolResult.failure("No saved survival build for this world", "NO_SAVED_BUILD");
        }

        SurvivalBuildRecord loaded = loadedOpt.get();
        if (loaded.phase() == SurvivalBuildPhase.COMPLETED || loaded.phase() == SurvivalBuildPhase.CANCELLED) {
            return ToolResult.failure("No saved survival build for this world", "NO_SAVED_BUILD");
        }

        DimensionId liveDim = new DimensionId(mc.level.dimension().identifier().toString());
        if (!loaded.dimension().equals(liveDim)) {
            return ToolResult.failure(
                "Saved survival build is in dimension " + loaded.dimension().value(),
                "DIMENSION_MISMATCH"
            );
        }

        SolveResult solved = new SupportOrderSolver().solve(loaded.blueprint());
        BlockPos3i min = loaded.blueprint().bounds().min();
        BlockPos3i offset = loaded.anchor().add(-min.x(), -min.y(), -min.z());
        List<PlacementStep> translatedSteps = SurvivalBuildPlanner.translateSteps(solved.steps(), offset);
        List<BlockPos3i> translatedScaffolds = SurvivalBuildPlanner.translatePositions(solved.scaffoldPositions(), offset);
        Map<BlockPos3i, BlockStateSpec> expected = buildExpectedMap(translatedSteps);
        int clampedStart = Math.min(loaded.stepCursor(), translatedSteps.size());
        int reconciledCursor = nextPendingStepIndex(mc.level, translatedSteps, clampedStart, expected);

        SurvivalBuildPhase nextPhase = SurvivalBuildPhase.PLANNING;
        if (reconciledCursor >= translatedSteps.size() && !loaded.scaffoldPlaced().isEmpty()) {
            nextPhase = SurvivalBuildPhase.TEARDOWN;
        }

        SurvivalBuildRecord resumed = new SurvivalBuildRecord(
            loaded.jobId(),
            loaded.blueprintId(),
            loaded.worldId(),
            loaded.dimension(),
            loaded.anchor(),
            loaded.blueprint(),
            reconciledCursor,
            loaded.scaffoldPlaced(),
            loaded.scaffoldTeardownCursor(),
            loaded.retriesByStep(),
            nextPhase,
            loaded.phase() == SurvivalBuildPhase.PAUSED_MISSING_MATERIALS ? null : loaded.lastError(),
            Map.of(),
            loaded.elapsedTicks()
        );

        try {
            store.save(resumed);
        } catch (IOException e) {
            return ToolResult.failure("Failed to save resumed build state: " + e.getMessage(), "SAVE_FAILED");
        }

        installState(resumed, translatedSteps, translatedScaffolds, expected, true);

        JsonObject payload = new JsonObject();
        payload.addProperty("jobId", resumed.jobId());
        payload.addProperty("blueprintId", resumed.blueprintId());
        payload.addProperty("state", resumed.phase().name());
        payload.addProperty("stepCursor", resumed.stepCursor());
        payload.addProperty("totalSteps", translatedSteps.size());
        payload.addProperty("scaffoldCount", translatedScaffolds.size());
        JsonObject anchorJson = new JsonObject();
        anchorJson.addProperty("x", resumed.anchor().x());
        anchorJson.addProperty("y", resumed.anchor().y());
        anchorJson.addProperty("z", resumed.anchor().z());
        payload.add("anchor", anchorJson);
        return ToolResult.success("Survival build resumed", payload.toString());
    }

    public void onReflexPreempt(Minecraft mc) {
        stopActiveBreak(mc);
        resetTransientActionState();
    }

    public void cancel(Minecraft mc) {
        stopActiveBreak(mc);
        closeBuilderContainerIfOpen(mc);
        if (phase != null && phase != SurvivalBuildPhase.COMPLETED && phase != SurvivalBuildPhase.CANCELLED) {
            phase = SurvivalBuildPhase.CANCELLED;
            active = false;
            saveCheckpointQuietly();
            publishSnapshot();
        } else {
            active = false;
        }
        resetSubState();
    }

    public void saveForDisconnect(Minecraft mc) {
        stopActiveBreak(mc);
        closeBuilderContainerIfOpen(mc);
        if (active && phase != null && phase != SurvivalBuildPhase.COMPLETED && phase != SurvivalBuildPhase.CANCELLED) {
            saveCheckpointQuietly();
        }
        clearMemoryState();
    }

    public Optional<BodyIntent> tick(
        Minecraft mc,
        long gameTime,
        WalkabilityGrid walkabilityGrid,
        SpatialMemoryStore spatialStore,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        if (!active || phase == null) {
            return Optional.empty();
        }
        if (phase == SurvivalBuildPhase.PAUSED_MISSING_MATERIALS
            || phase == SurvivalBuildPhase.COMPLETED
            || phase == SurvivalBuildPhase.CANCELLED) {
            active = false;
            return Optional.empty();
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) {
            return Optional.empty();
        }

        elapsedTicks++;
        Optional<BodyIntent> intent = switch (phase) {
            case PLANNING -> tickPlanning(mc, player, level, gameTime, spatialStore, eventBuffer, sseHub);
            case RESTOCKING -> tickRestocking(mc, player, level, gameTime, walkabilityGrid, spatialStore, eventBuffer, sseHub);
            case SCAFFOLDING -> tickScaffolding(mc, player, level, walkabilityGrid);
            case BUILDING -> tickBuilding(mc, player, level, gameTime, walkabilityGrid, eventBuffer, sseHub);
            case TEARDOWN -> tickTeardown(mc, player, level, gameTime, walkabilityGrid, eventBuffer, sseHub);
            default -> Optional.empty();
        };
        publishSnapshot();
        return intent;
    }

    private Optional<BodyIntent> tickPlanning(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        long gameTime,
        SpatialMemoryStore spatialStore,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        closeBuilderContainerIfOpen(mc);
        stopActiveBreak(mc);

        stepCursor = nextPendingStepIndex(level, steps, stepCursor, expectedByPos);
        if (stepCursor >= steps.size()) {
            if (!scaffoldPlaced.isEmpty()) {
                teardownOrder = new ArrayList<>(SurvivalBuildPlanner.safeTeardownOrder(scaffoldPlaced, realBlueprintPositions));
                scaffoldTeardownCursor = 0;
                phase = SurvivalBuildPhase.TEARDOWN;
                resetSubState();
                saveCheckpointQuietly();
                return Optional.of(BodyIntent.IDLE);
            }
            completeBuild(gameTime, eventBuffer, sseHub);
            return Optional.empty();
        }

        Map<String, Integer> remaining = new TreeMap<>();
        for (int i = stepCursor; i < steps.size(); i++) {
            PlacementStep step = steps.get(i);
            if (!matchesLiveStep(level, step)) {
                remaining.merge(step.state().baseItemId(), 1, Integer::sum);
            }
        }

        Map<String, Integer> inventoryCounts = countInventoryItems(player);
        MaterialManifest.DeficitReport invReport = new MaterialManifest(remaining).computeDeficits(inventoryCounts, List.of());
        Map<String, Integer> missingFromInv = new TreeMap<>(invReport.missing());

        Map<String, Integer> targetCounts = new TreeMap<>(remaining);
        PlacementStep nextStep = steps.get(stepCursor);
        BlockPos3i nextScaffold = findNextScaffoldNeeded(level, nextStep);
        if (nextScaffold != null) {
            int availableScaffolds = countAvailableScaffoldBlocks(inventoryCounts, remaining);
            if (availableScaffolds <= 0) {
                String preferred = selectPreferredScaffoldItem(spatialStore, BlockClassifier.toBlockPos3i(player.blockPosition()));
                int neededScaffolds = countPendingScaffolds(level, nextStep);
                missingFromInv.merge(preferred, neededScaffolds, Integer::sum);
                targetCounts.merge(preferred, neededScaffolds, Integer::sum);
            }
        }

        if (!missingFromInv.isEmpty()) {
            restockTargetCounts.clear();
            restockTargetCounts.putAll(targetCounts);
            triedContainers.clear();
            restockContainerPos = null;
            restockContainerKind = null;
            restockContainerBlockId = null;
            restockInteractSent = false;
            containerWaitTicks = 0;
            phase = SurvivalBuildPhase.RESTOCKING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        missingMaterials.clear();
        if (lastError != null && lastError.startsWith("Missing materials:")) {
            lastError = null;
        }
        if (nextScaffold != null) {
            activeScaffoldTarget = nextScaffold;
            phase = SurvivalBuildPhase.SCAFFOLDING;
            resetSubState();
            activeScaffoldTarget = nextScaffold;
            return Optional.of(BodyIntent.IDLE);
        }

        phase = SurvivalBuildPhase.BUILDING;
        resetSubState();
        return Optional.of(BodyIntent.IDLE);
    }

    private Optional<BodyIntent> tickRestocking(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        long gameTime,
        WalkabilityGrid walkabilityGrid,
        SpatialMemoryStore spatialStore,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        Map<String, Integer> invCounts = countInventoryItems(player);
        Map<String, Integer> neededNow = computeNeededNow(invCounts);
        if (neededNow.isEmpty()) {
            closeBuilderContainerIfOpen(mc);
            restockContainerPos = null;
            restockInteractSent = false;
            containerWaitTicks = 0;
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        if (openedContainerByBuilder && mc.gui.screen() instanceof AbstractContainerScreen<?> containerScreen) {
            containerWaitTicks++;
            if (containerWaitTicks < CONTAINER_SYNC_WAIT_TICKS) {
                return Optional.of(BodyIntent.IDLE);
            }
            AbstractContainerMenu menu = containerScreen.getMenu();
            if (menu == null || menu == player.inventoryMenu) {
                return Optional.of(BodyIntent.IDLE);
            }
            int takenSlot = findMatchingContainerSlot(menu, player.getInventory(), neededNow);
            if (takenSlot >= 0 && mc.gameMode != null) {
                mc.gameMode.handleContainerInput(menu.containerId, takenSlot, 0, ContainerInput.QUICK_MOVE, player);
                containerWaitTicks = 0;
                return Optional.of(BodyIntent.IDLE);
            }
            if (restockContainerPos != null) {
                triedContainers.add(restockContainerPos);
            }
            closeBuilderContainerIfOpen(mc);
            restockContainerPos = null;
            restockContainerKind = null;
            restockContainerBlockId = null;
            restockInteractSent = false;
            containerWaitTicks = 0;
            aimGate.reset();
            return Optional.of(BodyIntent.IDLE);
        }

        BlockPos3i playerPos = BlockClassifier.toBlockPos3i(player.blockPosition());
        if (restockInteractSent) {
            containerWaitTicks++;
            if (containerWaitTicks > CONTAINER_OPEN_TIMEOUT_TICKS) {
                if (restockContainerPos != null) {
                    triedContainers.add(restockContainerPos);
                }
                restockContainerPos = null;
                restockContainerKind = null;
                restockContainerBlockId = null;
                restockInteractSent = false;
                openedContainerByBuilder = false;
                containerWaitTicks = 0;
                aimGate.reset();
                return Optional.of(BodyIntent.IDLE);
            }
            if (restockContainerPos != null) {
                Direction face = selectFaceTowardPlayer(player, restockContainerPos);
                Vec3 hitVec = computeClickVec(restockContainerPos, face, 0.5);
                float[] targetAngles = anglesToward(player, hitVec);
                AimDecision aim = aimGate.update(
                    "restock:" + restockContainerPos.toKeyString(),
                    player.getYRot(),
                    player.getXRot(),
                    targetAngles[0],
                    targetAngles[1],
                    aimConfig,
                    true
                );
                if (aim.holdingGaze()) {
                    return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
                }
            }
            return Optional.of(BodyIntent.IDLE);
        }

        if (restockContainerPos == null) {
            InteractableRecord candidate = findBestContainer(spatialStore, level, playerPos, neededNow);
            if (candidate == null) {
                missingMaterials = new TreeMap<>(neededNow);
                phase = SurvivalBuildPhase.PAUSED_MISSING_MATERIALS;
                active = false;
                lastError = "Missing materials: " + formatMissing(missingMaterials);
                saveCheckpointQuietly();
                emitInterrupt(eventBuffer, sseHub, "MISSING_MATERIALS", playerPos, false, gameTime);
                return Optional.of(BodyIntent.IDLE);
            }
            restockContainerPos = candidate.pos();
            restockContainerKind = candidate.kind();
            restockContainerBlockId = candidate.blockId();
            aimGate.reset();
            clearPath();
        }

        double dist = player.getEyePosition().distanceTo(centerOf(restockContainerPos));
        if (dist > CONTAINER_REACH_DIST) {
            Optional<BodyIntent> move = navigateToReach(player, walkabilityGrid, restockContainerPos, Set.of(restockContainerPos), CONTAINER_REACH_DIST);
            if (move.isEmpty()) {
                triedContainers.add(restockContainerPos);
                restockContainerPos = null;
                restockContainerKind = null;
                restockContainerBlockId = null;
                aimGate.reset();
                clearPath();
                return Optional.of(BodyIntent.IDLE);
            }
            return move;
        }

        clearPath();
        Direction face = selectFaceTowardPlayer(player, restockContainerPos);
        Vec3 hitVec = computeClickVec(restockContainerPos, face, 0.5);
        float[] targetAngles = anglesToward(player, hitVec);
        AimDecision aim = aimGate.update(
            "restock:" + restockContainerPos.toKeyString(),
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

        if (mc.gameMode != null) {
            if (containerTracker != null) {
                containerTracker.recordInteraction(restockContainerPos, restockContainerKind, restockContainerBlockId);
            }
            logAimAudit("restock_open", restockContainerPos, aim, player);
            BlockPos mcPos = new BlockPos(restockContainerPos.x(), restockContainerPos.y(), restockContainerPos.z());
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(hitVec, face, mcPos, false));
            player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
            openedContainerByBuilder = true;
            restockInteractSent = true;
            containerWaitTicks = 0;
        }
        return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
    }

    private Optional<BodyIntent> tickScaffolding(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        WalkabilityGrid walkabilityGrid
    ) {
        if (activeScaffoldTarget == null || realBlueprintPositions.contains(activeScaffoldTarget)) {
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        if (awaitingVerify) {
            verifyWaitTicks++;
            ScaffoldSupport verifySupport = activeScaffoldSupport != null
                ? activeScaffoldSupport
                : findScaffoldSupport(level, activeScaffoldTarget);
            boolean sneakVerify = verifySupport != null && isInteractableAt(level, verifySupport.pos());
            Vec3 verifyHit = verifySupport != null ? scaffoldHitVec(verifySupport) : centerOf(activeScaffoldTarget);
            float[] verifyAngles = anglesToward(player, verifyHit);
            AimDecision aim = aimGate.update(
                "scaffold:" + activeScaffoldTarget.toKeyString(),
                player.getYRot(),
                player.getXRot(),
                verifyAngles[0],
                verifyAngles[1],
                aimConfig,
                true
            );
            if (isSolidAt(level, activeScaffoldTarget)) {
                if (aim.holdingGaze() && verifyWaitTicks < VERIFY_WAIT_TICKS) {
                    return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, sneakVerify));
                }
                scaffoldPlaced.add(activeScaffoldTarget);
                awaitingVerify = false;
                verifyWaitTicks = 0;
                activeScaffoldSupport = null;
                aimGate.reset();
                activeScaffoldTarget = null;
                saveCheckpointQuietly();
                phase = SurvivalBuildPhase.PLANNING;
                resetSubState();
                return Optional.of(BodyIntent.IDLE);
            }
            if (verifyWaitTicks >= VERIFY_WAIT_TICKS) {
                awaitingVerify = false;
                verifyWaitTicks = 0;
                activeScaffoldSupport = null;
                aimGate.reset();
            } else {
                return Optional.of(aim.holdingGaze()
                    ? aimIntent(aim.yaw(), aim.pitch(), null, sneakVerify)
                    : BodyIntent.IDLE);
            }
        }

        if (isSolidAt(level, activeScaffoldTarget)) {
            activeScaffoldTarget = null;
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        String scaffoldItem = pickScaffoldItemInInventory(player);
        if (scaffoldItem == null) {
            activeScaffoldTarget = null;
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        if (playerIntersects(player, activeScaffoldTarget)) {
            Optional<BodyIntent> move = navigateToReach(player, walkabilityGrid, activeScaffoldTarget, Set.of(activeScaffoldTarget), STAND_REACH_DIST);
            if (move.isPresent()) {
                return move;
            }
            if (activeScaffoldTarget.equals(BlockClassifier.toBlockPos3i(player.blockPosition()))) {
                float pitch = SmoothLookController.stepPitch(player.getXRot(), 90.0f, aimConfig.maxLookStepDegrees());
                int slot = ensureItemInHotbar(mc, player, scaffoldItem);
                return Optional.of(new BodyIntent(false, false, false, false, true, false, false, false, slot >= 0 ? slot : null, null, player.getYRot(), pitch, false));
            }
        }

        ScaffoldSupport support = findScaffoldSupport(level, activeScaffoldTarget);
        if (support == null) {
            BlockPos3i below = activeScaffoldTarget.add(0, -1, 0);
            if (scaffoldTargets.contains(below) && !isSolidAt(level, below)) {
                activeScaffoldTarget = below;
                activeScaffoldSupport = null;
                aimGate.reset();
                return Optional.of(BodyIntent.IDLE);
            }
            activeScaffoldTarget = null;
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        Vec3 hitVec = scaffoldHitVec(support);
        if (player.getEyePosition().distanceTo(hitVec) > MAX_REACH_DIST) {
            Optional<BodyIntent> move = navigateToReach(player, walkabilityGrid, activeScaffoldTarget, Set.of(activeScaffoldTarget), STAND_REACH_DIST);
            if (move.isPresent()) {
                return move;
            }
            activeScaffoldTarget = null;
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        boolean swapped = needsBackpackSwap(player, scaffoldItem);
        int hotbarSlot = ensureItemInHotbar(mc, player, scaffoldItem);
        if (hotbarSlot < 0) {
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        clearPath();
        boolean sneakForSupport = isInteractableAt(level, support.pos());
        float[] angles = anglesToward(player, hitVec);
        boolean readyToAct = !swapped && (!sneakForSupport || player.isShiftKeyDown());
        AimDecision aim = aimGate.update(
            "scaffold:" + activeScaffoldTarget.toKeyString(),
            player.getYRot(),
            player.getXRot(),
            angles[0],
            angles[1],
            aimConfig,
            readyToAct
        );
        if (!aim.shouldAct()) {
            return Optional.of(aimIntent(aim.yaw(), aim.pitch(), hotbarSlot, sneakForSupport));
        }

        if (mc.gameMode != null) {
            logAimAudit("scaffold_place", activeScaffoldTarget, aim, player);
            BlockPos mcSupport = new BlockPos(support.pos().x(), support.pos().y(), support.pos().z());
            Direction mcFace = toMcDirection(support.face());
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(hitVec, mcFace, mcSupport, false));
            player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
            activeScaffoldSupport = support;
            awaitingVerify = true;
            verifyWaitTicks = 0;
        }
        return Optional.of(aimIntent(aim.yaw(), aim.pitch(), hotbarSlot, sneakForSupport));
    }

    private Optional<BodyIntent> tickBuilding(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        long gameTime,
        WalkabilityGrid walkabilityGrid,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        if (!awaitingVerify && !breakingActive && !wrongBlockBreakPending) {
            stepCursor = nextPendingStepIndex(level, steps, stepCursor, expectedByPos);
            if (stepCursor >= steps.size()) {
                phase = SurvivalBuildPhase.PLANNING;
                resetSubState();
                return Optional.of(BodyIntent.IDLE);
            }
        }

        if (stepCursor >= steps.size()) {
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        PlacementStep step = steps.get(stepCursor);
        if (breakingActive || wrongBlockBreakPending) {
            return continueBreakingWrongBlock(mc, player, level, step.target(), walkabilityGrid);
        }

        if (awaitingVerify) {
            verifyWaitTicks++;
            Vec3 verifyHit = computeClickVec(step.supportPos(), step.clickFace(), step.hitY());
            float[] verifyAngles = anglesToward(player, verifyHit);
            boolean sneakVerify = isInteractableAt(level, step.supportPos());
            AimDecision aim = aimGate.update(
                buildAimKey(stepCursor, step.target()),
                player.getYRot(),
                player.getXRot(),
                verifyAngles[0],
                verifyAngles[1],
                aimConfig,
                true
            );
            if (matchesLiveStep(level, step)) {
                if (aim.holdingGaze() && verifyWaitTicks < VERIFY_WAIT_TICKS) {
                    return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, sneakVerify));
                }
                awaitingVerify = false;
                verifyWaitTicks = 0;
                aimGate.reset();
                stepCursor++;
                if (stepCursor % CHECKPOINT_INTERVAL_STEPS == 0) {
                    saveCheckpointQuietly();
                }
                if (stepCursor >= steps.size()) {
                    phase = SurvivalBuildPhase.PLANNING;
                    resetSubState();
                }
                return Optional.of(BodyIntent.IDLE);
            }
            if (verifyWaitTicks < VERIFY_WAIT_TICKS) {
                return Optional.of(aim.holdingGaze()
                    ? aimIntent(aim.yaw(), aim.pitch(), null, sneakVerify)
                    : BodyIntent.IDLE);
            }
            awaitingVerify = false;
            verifyWaitTicks = 0;
            aimGate.reset();
            int attempts = retriesByStep.merge(stepCursor, 1, Integer::sum);
            if (SurvivalBuildPlanner.shouldRetry(retriesByStep, stepCursor, MAX_PLACEMENT_RETRIES)) {
                BlockPos mcTarget = new BlockPos(step.target().x(), step.target().y(), step.target().z());
                if (!level.getBlockState(mcTarget).isAir()) {
                    wrongBlockBreakPending = true;
                    return beginBreakingBlock(mc, player, step.target());
                }
                return Optional.of(BodyIntent.IDLE);
            }
            failedStepsCount = countExhaustedRetries();
            lastError = "Placement retries exhausted at " + step.target().toKeyString() + " after " + attempts + " attempts for " + step.state().blockId();
            emitInterrupt(eventBuffer, sseHub, "PLACEMENT_RETRY_EXHAUSTED", step.target(), false, gameTime);
            stepCursor++;
            saveCheckpointQuietly();
            return Optional.of(BodyIntent.IDLE);
        }

        if (step.requiresScaffold() && !isSolidAt(level, step.supportPos())) {
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        String itemId = step.state().baseItemId();
        boolean swapped = needsBackpackSwap(player, itemId);
        int hotbarSlot = ensureItemInHotbar(mc, player, itemId);
        if (hotbarSlot < 0) {
            phase = SurvivalBuildPhase.PLANNING;
            resetSubState();
            return Optional.of(BodyIntent.IDLE);
        }

        Set<BlockPos3i> avoidSet = new HashSet<>(step.reservedPositions());
        avoidSet.add(step.target());
        boolean intersects = playerIntersectsAny(player, avoidSet);
        Vec3 hitVec = computeClickVec(step.supportPos(), step.clickFace(), step.hitY());
        double targetDist = player.getEyePosition().distanceTo(centerOf(step.target()));
        double hitDist = player.getEyePosition().distanceTo(hitVec);
        boolean directional = isDirectionalStep(step);
        Float preferredYaw = directional ? step.yaw() : null;
        float[] angles = anglesToward(player, hitVec);
        boolean outOfReach = intersects || targetDist > MAX_REACH_DIST || hitDist > MAX_REACH_DIST;

        if (outOfReach) {
            Optional<BodyIntent> move = navigateToReach(player, walkabilityGrid, step.target(), avoidSet, STAND_REACH_DIST, preferredYaw, hitVec);
            if (move.isPresent()) {
                return move;
            }
            int attempts = retriesByStep.merge(stepCursor, 1, Integer::sum);
            if (!SurvivalBuildPlanner.shouldRetry(retriesByStep, stepCursor, MAX_PLACEMENT_RETRIES)) {
                failedStepsCount = countExhaustedRetries();
                lastError = "Target unreachable at " + step.target().toKeyString() + " after " + attempts + " attempts";
                emitInterrupt(eventBuffer, sseHub, "PLACEMENT_RETRY_EXHAUSTED", step.target(), false, gameTime);
                stepCursor++;
                saveCheckpointQuietly();
            }
            return Optional.of(BodyIntent.IDLE);
        }

        if (requiresFacingYaw(step) && yawDiffDegrees(angles[0], step.yaw()) > FACING_YAW_TOLERANCE) {
            BlockPos3i playerPos = BlockClassifier.toBlockPos3i(player.blockPosition());
            boolean movingForThisStep = !currentPath.isEmpty() && step.target().equals(navGoal);
            if (movingForThisStep) {
                if (pathIndex >= currentPath.size() - 1 && playerPos.equals(currentPath.get(currentPath.size() - 1))) {
                    clearPath();
                    yawAlignAttemptedStep = stepCursor;
                } else {
                    Optional<BodyIntent> move = navigateToReach(player, walkabilityGrid, step.target(), avoidSet, STAND_REACH_DIST, preferredYaw, hitVec);
                    if (move.isPresent()) {
                        return move;
                    }
                    yawAlignAttemptedStep = stepCursor;
                }
            } else if (yawAlignAttemptedStep != stepCursor) {
                BlockPos3i aligned = findStandTile(walkabilityGrid, playerPos, step.target(), avoidSet, STAND_REACH_DIST, preferredYaw, hitVec);
                if (aligned != null
                    && !aligned.equals(playerPos)
                    && yawDiffDegrees(yawFromTileToPoint(aligned, hitVec), step.yaw()) <= FACING_YAW_TOLERANCE) {
                    PathResult path = findPathWithWaterFallback(walkabilityGrid, playerPos, aligned, player.isInWater());
                    if (path instanceof PathResult.Found found && !found.path().isEmpty()) {
                        startPath(step.target(), found);
                        Optional<BodyIntent> move = followCurrentPath(player, walkabilityGrid, step.target(), avoidSet, STAND_REACH_DIST, preferredYaw, hitVec);
                        if (move.isPresent()) {
                            return move;
                        }
                    }
                }
                yawAlignAttemptedStep = stepCursor;
            }
        }

        clearPath();
        boolean sneakForSupport = isInteractableAt(level, step.supportPos());
        boolean readyToAct = !swapped && (!sneakForSupport || player.isShiftKeyDown());
        AimDecision aim = aimGate.update(
            buildAimKey(stepCursor, step.target()),
            player.getYRot(),
            player.getXRot(),
            angles[0],
            angles[1],
            aimConfig,
            readyToAct
        );
        if (!aim.shouldAct()) {
            return Optional.of(aimIntent(aim.yaw(), aim.pitch(), hotbarSlot, sneakForSupport));
        }

        if (mc.gameMode != null) {
            logAimAudit("build_place", step.target(), aim, player);
            BlockPos mcSupport = new BlockPos(step.supportPos().x(), step.supportPos().y(), step.supportPos().z());
            Direction mcFace = toMcDirection(step.clickFace());
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(hitVec, mcFace, mcSupport, false));
            player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
            awaitingVerify = true;
            verifyWaitTicks = 0;
        }
        return Optional.of(aimIntent(aim.yaw(), aim.pitch(), hotbarSlot, sneakForSupport));
    }

    private Optional<BodyIntent> tickTeardown(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        long gameTime,
        WalkabilityGrid walkabilityGrid,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub
    ) {
        if (scaffoldPlaced.isEmpty()) {
            stopActiveBreak(mc);
            completeBuild(gameTime, eventBuffer, sseHub);
            return Optional.empty();
        }
        if (teardownOrder.isEmpty() || scaffoldTeardownCursor >= teardownOrder.size()) {
            teardownOrder = new ArrayList<>(SurvivalBuildPlanner.safeTeardownOrder(scaffoldPlaced, realBlueprintPositions));
            scaffoldTeardownCursor = 0;
            if (teardownOrder.isEmpty()) {
                scaffoldPlaced.clear();
                stopActiveBreak(mc);
                completeBuild(gameTime, eventBuffer, sseHub);
                return Optional.empty();
            }
        }

        BlockPos3i pos = teardownOrder.get(scaffoldTeardownCursor);
        if (realBlueprintPositions.contains(pos)) {
            scaffoldPlaced.remove(pos);
            scaffoldTeardownCursor++;
            stopActiveBreak(mc);
            return Optional.of(BodyIntent.IDLE);
        }

        BlockPos mcPos = new BlockPos(pos.x(), pos.y(), pos.z());
        if (level.getBlockState(mcPos).isAir()) {
            scaffoldPlaced.remove(pos);
            scaffoldTeardownCursor++;
            stopActiveBreak(mc);
            aimGate.reset();
            saveCheckpointQuietly();
            if (scaffoldPlaced.isEmpty()) {
                completeBuild(gameTime, eventBuffer, sseHub);
                return Optional.empty();
            }
            return Optional.of(BodyIntent.IDLE);
        }

        Vec3 targetCenter = centerOf(pos);
        if (player.getEyePosition().distanceTo(targetCenter) > MAX_REACH_DIST) {
            stopActiveBreak(mc);
            aimGate.reset();
            Optional<BodyIntent> move = navigateToReach(player, walkabilityGrid, pos, Set.of(pos), STAND_REACH_DIST);
            if (move.isPresent()) {
                return move;
            }
            scaffoldPlaced.remove(pos);
            scaffoldTeardownCursor++;
            lastError = "Skipped unreachable scaffold at " + pos.toKeyString();
            saveCheckpointQuietly();
            return Optional.of(BodyIntent.IDLE);
        }

        clearPath();
        float[] angles = anglesToward(player, targetCenter);
        return continueBreakingBlock(mc, player, pos, angles[0], angles[1], "teardown_break");
    }

    private Optional<BodyIntent> beginBreakingBlock(Minecraft mc, LocalPlayer player, BlockPos3i target) {
        float[] angles = anglesToward(player, centerOf(target));
        return continueBreakingBlock(mc, player, target, angles[0], angles[1], "wrong_block_break");
    }

    private Optional<BodyIntent> continueBreakingWrongBlock(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        BlockPos3i target,
        WalkabilityGrid walkabilityGrid
    ) {
        BlockPos mcTarget = new BlockPos(target.x(), target.y(), target.z());
        if (level.getBlockState(mcTarget).isAir()) {
            stopActiveBreak(mc);
            wrongBlockBreakPending = false;
            aimGate.reset();
            return Optional.of(BodyIntent.IDLE);
        }
        if (player.getEyePosition().distanceTo(centerOf(target)) > MAX_REACH_DIST) {
            stopActiveBreak(mc);
            aimGate.reset();
            Optional<BodyIntent> move = navigateToReach(player, walkabilityGrid, target, Set.of(target), STAND_REACH_DIST);
            return move.isPresent() ? move : Optional.of(BodyIntent.IDLE);
        }
        clearPath();
        float[] angles = anglesToward(player, centerOf(target));
        return continueBreakingBlock(mc, player, target, angles[0], angles[1], "wrong_block_break");
    }

    private Optional<BodyIntent> continueBreakingBlock(
        Minecraft mc,
        LocalPlayer player,
        BlockPos3i target,
        float targetYaw,
        float targetPitch,
        String auditKind
    ) {
        if (mc.gameMode == null) {
            return Optional.of(BodyIntent.IDLE);
        }
        BlockPos mcPos = new BlockPos(target.x(), target.y(), target.z());
        Direction face = selectFaceTowardPlayer(player, target);
        if (!breakingActive || !target.equals(breakingTarget)) {
            if (breakingActive) {
                stopActiveBreak(mc);
            }
            AimDecision aim = aimGate.update(
                "break:" + auditKind + ":" + target.toKeyString(),
                player.getYRot(),
                player.getXRot(),
                targetYaw,
                targetPitch,
                aimConfig,
                true
            );
            if (!aim.shouldAct()) {
                return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
            }
            logAimAudit(auditKind, target, aim, player);
            mc.gameMode.startDestroyBlock(mcPos, face);
            player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
            breakingActive = true;
            breakingTarget = target;
            breakingTicks = 1;
            return Optional.of(aimIntent(aim.yaw(), aim.pitch(), null, false));
        }
        mc.gameMode.continueDestroyBlock(mcPos, face);
        breakingTicks++;
        if (breakingTicks > MAX_BREAK_TICKS) {
            stopActiveBreak(mc);
            wrongBlockBreakPending = false;
            aimGate.reset();
            return Optional.of(BodyIntent.IDLE);
        }
        return Optional.of(lookIntent(player, targetYaw, targetPitch, null, false));
    }

    private void stopActiveBreak(Minecraft mc) {
        if (breakingActive) {
            if (mc != null && mc.gameMode != null) {
                mc.gameMode.stopDestroyBlock();
            }
            breakingActive = false;
            breakingTarget = null;
            breakingTicks = 0;
        }
    }

    private void closeBuilderContainerIfOpen(Minecraft mc) {
        if (openedContainerByBuilder) {
            if (mc != null && mc.player != null && mc.gui != null && mc.gui.screen() instanceof AbstractContainerScreen<?>) {
                mc.player.closeContainer();
            }
            openedContainerByBuilder = false;
        }
    }

    private void completeBuild(long gameTime, EphemeralEventBuffer eventBuffer, SseEventHub sseHub) {
        String completedBlueprintId = blueprintId;
        WorldId completedWorld = worldId;
        Set<CellKey> cellsToRefresh = Set.copyOf(affectedCells);

        phase = SurvivalBuildPhase.COMPLETED;
        active = false;
        lastError = null;
        missingMaterials.clear();
        if (completedWorld != null) {
            try {
                store.clear(completedWorld);
            } catch (IOException e) {
                LOGGER.warn("Failed to clear completed survival build for {}: {}", completedWorld.value(), e.getMessage());
            }
        }
        if (capturePipeline != null && !cellsToRefresh.isEmpty()) {
            capturePipeline.markSectionsDirty(cellsToRefresh);
        }
        if (eventBuffer != null && sseHub != null) {
            WorldEvent.ChatMessage event = new WorldEvent.ChatMessage(
                "mine3d",
                "Survival build completed: " + completedBlueprintId,
                gameTime
            );
            eventBuffer.push(event);
            sseHub.publish(event);
        }
        publishSnapshot();
        resetSubState();
    }

    private Optional<BodyIntent> navigateToReach(
        LocalPlayer player,
        WalkabilityGrid grid,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach
    ) {
        return navigateToReach(player, grid, target, avoidStandingIn, maxReach, null, centerOf(target));
    }

    private Optional<BodyIntent> navigateToReach(
        LocalPlayer player,
        WalkabilityGrid grid,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach,
        Float preferredYaw,
        Vec3 aimPoint
    ) {
        BlockPos3i playerPos = BlockClassifier.toBlockPos3i(player.blockPosition());
        if (currentPath.isEmpty() || pathIndex >= currentPath.size() || !target.equals(navGoal)) {
            BlockPos3i standTile = findStandTile(grid, playerPos, target, avoidStandingIn, maxReach, preferredYaw, aimPoint);
            if (standTile == null) {
                return Optional.empty();
            }
            PathResult path = findPathWithWaterFallback(grid, playerPos, standTile, player.isInWater());
            if (!(path instanceof PathResult.Found found) || found.path().isEmpty()) {
                return Optional.empty();
            }
            startPath(target, found);
        }
        return followCurrentPath(player, grid, target, avoidStandingIn, maxReach, preferredYaw, aimPoint);
    }

    private void startPath(BlockPos3i target, PathResult.Found found) {
        currentPath = new ArrayList<>(found.path());
        pathIndex = currentPath.size() > 1 ? 1 : 0;
        navGoal = target;
        stuckReplans = 0;
        watchdog.resetForNewWaypoint(currentPath.get(pathIndex));
    }

    private Optional<BodyIntent> followCurrentPath(
        LocalPlayer player,
        WalkabilityGrid grid,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach,
        Float preferredYaw,
        Vec3 aimPoint
    ) {
        BlockPos3i playerPos = BlockClassifier.toBlockPos3i(player.blockPosition());
        while (pathIndex < currentPath.size() - 1 && isWaypointReached(playerPos, currentPath.get(pathIndex), player)) {
            pathIndex++;
            watchdog.reset();
        }
        if (pathIndex >= currentPath.size()) {
            clearPath();
            return Optional.of(BodyIntent.IDLE);
        }

        BlockPos3i wp = currentPath.get(pathIndex);
        StuckWatchdog.Action action = watchdog.update(playerPos, wp);
        boolean nudge = false;
        if (action == StuckWatchdog.Action.EXHAUSTED || action == StuckWatchdog.Action.REPLAN) {
            stuckReplans++;
            if (stuckReplans > MAX_STUCK_REPLANS) {
                clearPath();
                return Optional.empty();
            }
            nudge = action == StuckWatchdog.Action.REPLAN;
            BlockPos3i standTile = findStandTile(grid, playerPos, target, avoidStandingIn, maxReach, preferredYaw, aimPoint);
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
        boolean jump = nudge || wp.y() > playerPos.y() || player.isInWater();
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

    private BlockPos3i findStandTile(
        WalkabilityGrid grid,
        BlockPos3i playerPos,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach
    ) {
        return findStandTile(grid, playerPos, target, avoidStandingIn, maxReach, null, centerOf(target));
    }

    private BlockPos3i findStandTile(
        WalkabilityGrid grid,
        BlockPos3i playerPos,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach,
        Float preferredYaw,
        Vec3 aimPoint
    ) {
        List<BlockPos3i> candidates = new ArrayList<>();
        double maxReachSq = maxReach * maxReach;
        for (int dy = -4; dy <= 2; dy++) {
            int y = target.y() + dy;
            for (int dx = -3; dx <= 3; dx++) {
                int x = target.x() + dx;
                for (int dz = -3; dz <= 3; dz++) {
                    int z = target.z() + dz;
                    BlockPos3i stand = new BlockPos3i(x, y, z);
                    BlockPos3i head = stand.add(0, 1, 0);
                    if (avoidStandingIn.contains(stand) || avoidStandingIn.contains(head)) {
                        continue;
                    }
                    double ex = (x + 0.5) - (target.x() + 0.5);
                    double ey = (y + 1.62) - (target.y() + 0.5);
                    double ez = (z + 0.5) - (target.z() + 0.5);
                    if (ex * ex + ey * ey + ez * ez > maxReachSq) {
                        continue;
                    }
                    BlockPos3i ground = stand.add(0, -1, 0);
                    if (!grid.isStandable(ground) || grid.isHazard(ground)) {
                        continue;
                    }
                    if (!grid.isPassable(stand) || grid.isHazard(stand)) {
                        continue;
                    }
                    if (!grid.isPassable(head) || grid.isHazard(head)) {
                        continue;
                    }
                    candidates.add(stand);
                }
            }
        }
        if (preferredYaw != null) {
            candidates.sort(Comparator
                .comparingInt((BlockPos3i c) -> yawDiffDegrees(yawFromTileToPoint(c, aimPoint), preferredYaw) <= FACING_YAW_TOLERANCE ? 0 : 1)
                .thenComparingInt((BlockPos3i c) -> (int) (yawDiffDegrees(yawFromTileToPoint(c, aimPoint), preferredYaw) / 15.0f))
                .thenComparingInt((BlockPos3i c) -> Math.abs(c.y() - playerPos.y()) <= 1 ? 0 : 1)
                .thenComparingLong(playerPos::distanceSquared)
                .thenComparing(Blueprint.POS_ORDER));
        } else {
            candidates.sort(Comparator
                .comparingInt((BlockPos3i c) -> Math.abs(c.y() - playerPos.y()) <= 1 ? 0 : 1)
                .thenComparingLong(playerPos::distanceSquared)
                .thenComparing(Blueprint.POS_ORDER));
        }
        int probes = 0;
        for (BlockPos3i candidate : candidates) {
            if (candidate.equals(playerPos)) {
                return candidate;
            }
            if (probes >= MAX_STAND_CANDIDATE_PROBES) {
                break;
            }
            probes++;
            PathResult test = findPathWithWaterFallback(grid, playerPos, candidate, false);
            if (test instanceof PathResult.Found) {
                return candidate;
            }
        }
        return null;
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

    private InteractableRecord findBestContainer(
        SpatialMemoryStore spatialStore,
        ClientLevel level,
        BlockPos3i playerPos,
        Map<String, Integer> needed
    ) {
        if (spatialStore == null) {
            return null;
        }
        List<SpatialCell> cells = spatialStore.queryArea(dimension, playerPos, CONTAINER_SEARCH_RADIUS, null);
        long maxDistSq = (long) CONTAINER_SEARCH_RADIUS * CONTAINER_SEARCH_RADIUS;
        InteractableRecord best = null;
        int bestMatchQty = 0;
        long bestDistSq = Long.MAX_VALUE;
        InteractableRecord nearestUnknown = null;
        long nearestUnknownDistSq = Long.MAX_VALUE;

        for (SpatialCell cell : cells) {
            for (InteractableRecord record : cell.interactables().values()) {
                if (record.kind() != InteractableKind.CHEST
                    && record.kind() != InteractableKind.BARREL
                    && record.kind() != InteractableKind.SHULKER_BOX) {
                    continue;
                }
                if (triedContainers.contains(record.pos())) {
                    continue;
                }
                long distSq = playerPos.distanceSquared(record.pos());
                if (distSq > maxDistSq) {
                    continue;
                }
                BlockPos mcPos = new BlockPos(record.pos().x(), record.pos().y(), record.pos().z());
                if (level.hasChunk(record.pos().chunkX(), record.pos().chunkZ())) {
                    InteractableKind liveKind = BlockClassifier.interactableKind(level.getBlockState(mcPos));
                    if (liveKind != InteractableKind.CHEST
                        && liveKind != InteractableKind.BARREL
                        && liveKind != InteractableKind.SHULKER_BOX) {
                        continue;
                    }
                }
                if (record.containerSummary().isEmpty()) {
                    if (distSq < nearestUnknownDistSq) {
                        nearestUnknown = record;
                        nearestUnknownDistSq = distSq;
                    }
                    continue;
                }
                int matchQty = 0;
                for (Map.Entry<String, Integer> deficitEntry : needed.entrySet()) {
                    int have = record.containerSummary().getOrDefault(deficitEntry.getKey(), 0);
                    if (have > 0) {
                        matchQty += Math.min(have, deficitEntry.getValue());
                    }
                }
                if (matchQty <= 0) {
                    continue;
                }
                if (best == null || matchQty > bestMatchQty || (matchQty == bestMatchQty && distSq < bestDistSq)) {
                    best = record;
                    bestMatchQty = matchQty;
                    bestDistSq = distSq;
                }
            }
        }
        return best != null ? best : nearestUnknown;
    }

    private int findMatchingContainerSlot(
        AbstractContainerMenu menu,
        Inventory playerInventory,
        Map<String, Integer> needed
    ) {
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            if (slot == null || slot.container == playerInventory) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            String itemId = classifier.itemId(stack.getItem());
            if (needed.getOrDefault(itemId, 0) > 0) {
                return i;
            }
        }
        return -1;
    }

    private BlockPos3i findNextScaffoldNeeded(ClientLevel level, PlacementStep step) {
        if (!step.requiresScaffold() || isSolidAt(level, step.supportPos())) {
            return null;
        }
        Set<BlockPos3i> targetSet = new HashSet<>(scaffoldTargets);
        BlockPos3i cursor = step.supportPos();
        BlockPos3i lowestMissing = null;
        while (targetSet.contains(cursor) && !realBlueprintPositions.contains(cursor) && !isSolidAt(level, cursor)) {
            lowestMissing = cursor;
            cursor = cursor.add(0, -1, 0);
        }
        if (lowestMissing != null) {
            return lowestMissing;
        }
        for (BlockPos3i pos : scaffoldTargets) {
            if (!realBlueprintPositions.contains(pos) && !isSolidAt(level, pos) && pos.y() < step.target().y()) {
                return pos;
            }
        }
        return null;
    }

    private int countPendingScaffolds(ClientLevel level, PlacementStep step) {
        if (!step.requiresScaffold() || isSolidAt(level, step.supportPos())) {
            return 0;
        }
        Set<BlockPos3i> targetSet = new HashSet<>(scaffoldTargets);
        int count = 0;
        BlockPos3i cursor = step.supportPos();
        while (targetSet.contains(cursor) && !realBlueprintPositions.contains(cursor) && !isSolidAt(level, cursor)) {
            count++;
            cursor = cursor.add(0, -1, 0);
        }
        return Math.max(1, count);
    }

    private static ScaffoldSupport findScaffoldSupport(ClientLevel level, BlockPos3i target) {
        Face[] order = {Face.DOWN, Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST, Face.UP};
        for (Face dir : order) {
            BlockPos3i neighbor = dir.offset(target);
            if (isSolidAt(level, neighbor)) {
                return new ScaffoldSupport(neighbor, dir.opposite());
            }
        }
        return null;
    }

    private String pickScaffoldItemInInventory(LocalPlayer player) {
        Map<String, Integer> invCounts = countInventoryItems(player);
        Map<String, Integer> remainingBlueprint = new HashMap<>();
        for (int i = stepCursor; i < steps.size(); i++) {
            remainingBlueprint.merge(steps.get(i).state().baseItemId(), 1, Integer::sum);
        }
        for (String itemId : SCAFFOLD_ITEMS) {
            int have = invCounts.getOrDefault(itemId, 0);
            int reserved = remainingBlueprint.getOrDefault(itemId, 0);
            if (have > reserved) {
                return itemId;
            }
        }
        for (String itemId : SCAFFOLD_ITEMS) {
            if (invCounts.getOrDefault(itemId, 0) > 0) {
                return itemId;
            }
        }
        return null;
    }

    private static int countAvailableScaffoldBlocks(
        Map<String, Integer> invCounts,
        Map<String, Integer> remainingBlueprint
    ) {
        int extra = 0;
        int total = 0;
        for (String itemId : SCAFFOLD_ITEMS) {
            int have = invCounts.getOrDefault(itemId, 0);
            total += have;
            extra += Math.max(0, have - remainingBlueprint.getOrDefault(itemId, 0));
        }
        return extra > 0 ? extra : total;
    }

    private String selectPreferredScaffoldItem(SpatialMemoryStore spatialStore, BlockPos3i playerPos) {
        if (spatialStore != null) {
            List<SpatialCell> cells = spatialStore.queryArea(dimension, playerPos, CONTAINER_SEARCH_RADIUS, null);
            for (String scaffoldId : SCAFFOLD_ITEMS) {
                for (SpatialCell cell : cells) {
                    for (InteractableRecord rec : cell.interactables().values()) {
                        if (rec.containerSummary().getOrDefault(scaffoldId, 0) > 0) {
                            return scaffoldId;
                        }
                    }
                }
            }
        }
        return SCAFFOLD_ITEMS.getFirst();
    }

    private boolean needsBackpackSwap(LocalPlayer player, String itemId) {
        Inventory inv = player.getInventory();
        int hotbarSize = Inventory.getSelectionSize();
        for (int i = 0; i < hotbarSize; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && classifier.itemId(stack.getItem()).equals(itemId)) {
                return false;
            }
        }
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        for (int i = hotbarSize; i < limit; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && classifier.itemId(stack.getItem()).equals(itemId)) {
                return true;
            }
        }
        return false;
    }

    private int ensureItemInHotbar(Minecraft mc, LocalPlayer player, String itemId) {
        Inventory inv = player.getInventory();
        int selected = inv.getSelectedSlot();
        int hotbarSize = Inventory.getSelectionSize();
        ItemStack selectedStack = inv.getItem(selected);
        if (!selectedStack.isEmpty() && classifier.itemId(selectedStack.getItem()).equals(itemId)) {
            return selected;
        }
        for (int i = 0; i < hotbarSize; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && classifier.itemId(stack.getItem()).equals(itemId)) {
                inv.setSelectedSlot(i);
                return i;
            }
        }
        if (mc.gameMode == null || player.containerMenu != player.inventoryMenu) {
            return -1;
        }
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        int backpackSlot = -1;
        for (int i = hotbarSize; i < limit; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && classifier.itemId(stack.getItem()).equals(itemId)) {
                backpackSlot = i;
                break;
            }
        }
        if (backpackSlot < 0) {
            return -1;
        }
        int targetHotbar = chooseHotbarSwapSlot(inv);
        int menuSlot = invSlotToContainerSlot(backpackSlot);
        mc.gameMode.handleContainerInput(
            player.inventoryMenu.containerId,
            menuSlot,
            targetHotbar,
            ContainerInput.SWAP,
            player
        );
        inv.setSelectedSlot(targetHotbar);
        return targetHotbar;
    }

    private static int chooseHotbarSwapSlot(Inventory inv) {
        int hotbarSize = Inventory.getSelectionSize();
        for (int i = 0; i < hotbarSize; i++) {
            if (inv.getItem(i).isEmpty()) {
                return i;
            }
        }
        for (int i = hotbarSize - 1; i >= 0; i--) {
            ItemStack stack = inv.getItem(i);
            if (!stack.has(DataComponents.FOOD)
                && stack.getItem() != Items.WATER_BUCKET
                && stack.getItem() != Items.SHIELD) {
                return i;
            }
        }
        return hotbarSize - 1;
    }

    private static int invSlotToContainerSlot(int invSlot) {
        int hotbarSize = Inventory.getSelectionSize();
        if (invSlot >= 0 && invSlot < hotbarSize) {
            return InventoryMenu.USE_ROW_SLOT_START + invSlot;
        }
        if (invSlot >= hotbarSize && invSlot < InventoryMenu.INV_SLOT_END) {
            return invSlot;
        }
        throw new IllegalArgumentException("Inventory slot outside main/hotbar range: " + invSlot);
    }

    private Map<String, Integer> countInventoryItems(LocalPlayer player) {
        Inventory inv = player.getInventory();
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        Map<String, Integer> counts = new TreeMap<>();
        for (int i = 0; i < limit; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty()) {
                counts.merge(classifier.itemId(stack.getItem()), stack.getCount(), Integer::sum);
            }
        }
        return counts;
    }

    private Map<String, Integer> computeNeededNow(Map<String, Integer> invCounts) {
        Map<String, Integer> needed = new TreeMap<>();
        for (Map.Entry<String, Integer> entry : restockTargetCounts.entrySet()) {
            int deficit = entry.getValue() - invCounts.getOrDefault(entry.getKey(), 0);
            if (deficit > 0) {
                needed.put(entry.getKey(), deficit);
            }
        }
        return needed;
    }

    private void installState(
        SurvivalBuildRecord record,
        List<PlacementStep> translatedSteps,
        List<BlockPos3i> translatedScaffolds,
        Map<BlockPos3i, BlockStateSpec> expected,
        boolean markActive
    ) {
        this.jobId = record.jobId();
        this.blueprintId = record.blueprintId();
        this.worldId = record.worldId();
        this.dimension = record.dimension();
        this.anchor = record.anchor();
        this.blueprint = record.blueprint();
        this.steps = translatedSteps;
        this.expectedByPos = expected;
        this.scaffoldTargets = translatedScaffolds;
        this.realBlueprintPositions = computeRealBlueprintPositions(translatedSteps);
        this.affectedCells = computeAffectedCells(record.dimension(), translatedSteps, translatedScaffolds);
        this.scaffoldPlaced = new TreeSet<>(Blueprint.POS_ORDER);
        this.scaffoldPlaced.addAll(record.scaffoldPlaced());
        this.teardownOrder = new ArrayList<>(SurvivalBuildPlanner.safeTeardownOrder(this.scaffoldPlaced, this.realBlueprintPositions));
        this.retriesByStep = new TreeMap<>(record.retriesByStep());
        this.missingMaterials = new TreeMap<>(record.missingMaterials());
        this.stepCursor = record.stepCursor();
        this.scaffoldTeardownCursor = record.scaffoldTeardownCursor();
        this.failedStepsCount = countExhaustedRetries();
        this.phase = record.phase();
        this.lastError = record.lastError();
        this.elapsedTicks = record.elapsedTicks();
        this.active = markActive;
        this.yawAlignAttemptedStep = -1;
        resetSubState();
        triedContainers.clear();
        restockTargetCounts.clear();
        publishSnapshot();
    }

    private void clearMemoryState() {
        active = false;
        jobId = null;
        blueprintId = null;
        worldId = null;
        dimension = null;
        anchor = null;
        blueprint = null;
        steps = List.of();
        expectedByPos = Map.of();
        realBlueprintPositions = Set.of();
        scaffoldTargets = List.of();
        teardownOrder = List.of();
        scaffoldPlaced.clear();
        retriesByStep.clear();
        missingMaterials.clear();
        affectedCells = Set.of();
        stepCursor = 0;
        scaffoldTeardownCursor = 0;
        failedStepsCount = 0;
        phase = null;
        lastError = null;
        elapsedTicks = 0L;
        yawAlignAttemptedStep = -1;
        triedContainers.clear();
        restockTargetCounts.clear();
        resetSubState();
        snapshotRef.set(null);
    }

    private void resetSubState() {
        resetTransientActionState();
        activeScaffoldTarget = null;
        activeScaffoldSupport = null;
        restockContainerPos = null;
        restockContainerKind = null;
        restockContainerBlockId = null;
        restockInteractSent = false;
        containerWaitTicks = 0;
    }

    private void resetTransientActionState() {
        clearPath();
        aimGate.reset();
        awaitingVerify = false;
        verifyWaitTicks = 0;
        wrongBlockBreakPending = false;
    }

    private void clearPath() {
        currentPath.clear();
        pathIndex = 0;
        navGoal = null;
        stuckReplans = 0;
        watchdog.reset();
    }

    private void saveCheckpointQuietly() {
        if (worldId == null || dimension == null || blueprint == null || jobId == null || blueprintId == null || anchor == null || phase == null) {
            return;
        }
        SurvivalBuildRecord record = new SurvivalBuildRecord(
            jobId,
            blueprintId,
            worldId,
            dimension,
            anchor,
            blueprint,
            stepCursor,
            scaffoldPlaced,
            scaffoldTeardownCursor,
            retriesByStep,
            phase,
            lastError,
            missingMaterials,
            elapsedTicks
        );
        try {
            store.save(record);
        } catch (IOException e) {
            LOGGER.warn("Failed to checkpoint survival build {}: {}", jobId, e.getMessage());
        }
    }

    private void publishSnapshot() {
        if (phase == null) {
            snapshotRef.set(null);
            return;
        }
        snapshotRef.set(new BuildProgressSnapshot(
            jobId,
            blueprintId,
            MODE_SURVIVAL,
            phase.name(),
            stepCursor,
            steps.size(),
            failedStepsCount,
            elapsedTicks,
            0.0,
            lastError,
            CreativeBuildExecutor.INSTANCE.progress().undoStackDepth()
        ));
    }

    private int countExhaustedRetries() {
        int exhausted = 0;
        for (int count : retriesByStep.values()) {
            if (count >= MAX_PLACEMENT_RETRIES) {
                exhausted++;
            }
        }
        return exhausted;
    }

    private static void emitInterrupt(
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub,
        String reason,
        BlockPos3i pos,
        boolean suggestedDetour,
        long gameTime
    ) {
        if (eventBuffer == null || sseHub == null) {
            return;
        }
        WorldEvent.ReflexInterrupt event = new WorldEvent.ReflexInterrupt(reason, pos, suggestedDetour, gameTime);
        eventBuffer.push(event);
        sseHub.publish(event);
    }

    private static Map<BlockPos3i, BlockStateSpec> buildExpectedMap(List<PlacementStep> translatedSteps) {
        Map<BlockPos3i, BlockStateSpec> expected = new HashMap<>();
        for (PlacementStep step : translatedSteps) {
            expected.put(step.target(), step.state());
            step.state().secondaryHalfOffset().ifPresent(offset -> {
                BlockPos3i secPos = step.target().add(offset.x(), offset.y(), offset.z());
                if (step.reservedPositions().contains(secPos)) {
                    expected.put(secPos, step.state().secondaryHalfState());
                }
            });
        }
        return expected;
    }

    private static Set<BlockPos3i> computeRealBlueprintPositions(List<PlacementStep> translatedSteps) {
        Set<BlockPos3i> real = new HashSet<>();
        for (PlacementStep step : translatedSteps) {
            real.add(step.target());
            real.addAll(step.reservedPositions());
        }
        return Set.copyOf(real);
    }

    private static Set<CellKey> computeAffectedCells(
        DimensionId dimension,
        List<PlacementStep> translatedSteps,
        List<BlockPos3i> translatedScaffolds
    ) {
        Set<CellKey> cells = new HashSet<>();
        for (PlacementStep step : translatedSteps) {
            cells.add(CellKey.fromBlockPos(dimension, step.target()));
            for (BlockPos3i reserved : step.reservedPositions()) {
                cells.add(CellKey.fromBlockPos(dimension, reserved));
            }
        }
        for (BlockPos3i scaffold : translatedScaffolds) {
            cells.add(CellKey.fromBlockPos(dimension, scaffold));
        }
        return Set.copyOf(cells);
    }

    private static int nextPendingStepIndex(
        ClientLevel level,
        List<PlacementStep> translatedSteps,
        int startCursor,
        Map<BlockPos3i, BlockStateSpec> expected
    ) {
        return SurvivalBuildPlanner.nextPendingStepIndex(
            translatedSteps,
            startCursor,
            pos -> readNormalizedSpec(level, pos, expected)
        );
    }

    private static BlockStateSpec readNormalizedSpec(
        ClientLevel level,
        BlockPos3i pos,
        Map<BlockPos3i, BlockStateSpec> expected
    ) {
        BlockStateSpec live = readRawSpec(level, pos);
        BlockStateSpec want = expected.get(pos);
        if (want != null && matchesState(want, live)) {
            return want;
        }
        return live;
    }

    private static BlockStateSpec readRawSpec(ClientLevel level, BlockPos3i pos) {
        BlockPos mcPos = new BlockPos(pos.x(), pos.y(), pos.z());
        return ServerBlockStateMapper.toSpec(level.getBlockState(mcPos));
    }

    private static boolean matchesLiveStep(ClientLevel level, PlacementStep step) {
        BlockStateSpec live = readRawSpec(level, step.target());
        if (!matchesState(step.state(), live)) {
            return false;
        }
        return step.state().secondaryHalfOffset().map(offset -> {
            BlockPos3i secPos = step.target().add(offset.x(), offset.y(), offset.z());
            if (!step.reservedPositions().contains(secPos)) {
                return true;
            }
            return matchesState(step.state().secondaryHalfState(), readRawSpec(level, secPos));
        }).orElse(true);
    }

    static boolean matchesState(BlockStateSpec expected, BlockStateSpec actual) {
        if (!expected.blockId().equals(actual.blockId())) {
            return false;
        }
        for (Map.Entry<String, String> entry : expected.properties().entrySet()) {
            if (!entry.getValue().equals(actual.properties().get(entry.getKey()))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isInteractableAt(ClientLevel level, BlockPos3i pos) {
        if (level.isOutsideBuildHeight(pos.y()) || !level.hasChunk(pos.chunkX(), pos.chunkZ())) {
            return false;
        }
        BlockPos mcPos = new BlockPos(pos.x(), pos.y(), pos.z());
        return BlockClassifier.interactableKind(level.getBlockState(mcPos)) != null;
    }

    private static boolean isSolidAt(ClientLevel level, BlockPos3i pos) {
        if (level.isOutsideBuildHeight(pos.y()) || !level.hasChunk(pos.chunkX(), pos.chunkZ())) {
            return false;
        }
        BlockPos mcPos = new BlockPos(pos.x(), pos.y(), pos.z());
        BlockState state = level.getBlockState(mcPos);
        return BlockClassifier.isSolid(state, level, mcPos);
    }

    private static boolean playerIntersects(LocalPlayer player, BlockPos3i pos) {
        return player.getBoundingBox().intersects(new BlockPos(pos.x(), pos.y(), pos.z()));
    }

    private static boolean playerIntersectsAny(LocalPlayer player, Set<BlockPos3i> positions) {
        for (BlockPos3i pos : positions) {
            if (playerIntersects(player, pos)) {
                return true;
            }
        }
        return false;
    }

    private static Vec3 centerOf(BlockPos3i pos) {
        return new Vec3(pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5);
    }

    private static Vec3 computeClickVec(BlockPos3i supportPos, Face clickFace, double hitY) {
        double clampedY = Math.max(0.0, Math.min(1.0, hitY));
        double x = supportPos.x();
        double y = supportPos.y();
        double z = supportPos.z();
        return switch (clickFace) {
            case UP -> new Vec3(x + 0.5, y + 1.0, z + 0.5);
            case DOWN -> new Vec3(x + 0.5, y, z + 0.5);
            case NORTH -> new Vec3(x + 0.5, y + clampedY, z);
            case SOUTH -> new Vec3(x + 0.5, y + clampedY, z + 1.0);
            case WEST -> new Vec3(x, y + clampedY, z + 0.5);
            case EAST -> new Vec3(x + 1.0, y + clampedY, z + 0.5);
        };
    }

    private static Vec3 computeClickVec(BlockPos3i supportPos, Direction face, double hitY) {
        return computeClickVec(supportPos, switch (face) {
            case UP -> Face.UP;
            case DOWN -> Face.DOWN;
            case NORTH -> Face.NORTH;
            case SOUTH -> Face.SOUTH;
            case WEST -> Face.WEST;
            case EAST -> Face.EAST;
        }, hitY);
    }

    private static Direction toMcDirection(Face face) {
        return switch (face) {
            case UP -> Direction.UP;
            case DOWN -> Direction.DOWN;
            case NORTH -> Direction.NORTH;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
            case EAST -> Direction.EAST;
        };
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

    private static Vec3 scaffoldHitVec(ScaffoldSupport support) {
        return computeClickVec(support.pos(), support.face(), support.face() == Face.UP ? 1.0 : support.face() == Face.DOWN ? 0.0 : 0.5);
    }

    private static String buildAimKey(int cursor, BlockPos3i target) {
        return "build:" + cursor + ":" + target.toKeyString();
    }

    private static boolean isDirectionalStep(PlacementStep step) {
        Map<String, String> props = step.state().properties();
        if (props.containsKey("facing") || props.containsKey("axis") || props.containsKey("rotation")) {
            return true;
        }
        String blockId = step.state().blockId();
        return blockId.endsWith("_stairs")
            || blockId.endsWith("_door")
            || blockId.endsWith("_trapdoor")
            || blockId.endsWith("_slab")
            || blockId.endsWith("_log");
    }

    private static boolean requiresFacingYaw(PlacementStep step) {
        BlockStateSpec state = step.state();
        return state.properties().containsKey("facing")
            && (state.isDoor() || state.isBed() || state.blockId().endsWith("_stairs"));
    }

    private static float yawFromTileToPoint(BlockPos3i tile, Vec3 aimPoint) {
        return SmoothLookController.yawToward(aimPoint.x - (tile.x() + 0.5), aimPoint.z - (tile.z() + 0.5));
    }

    private static float yawDiffDegrees(float yawA, float yawB) {
        return Math.abs(SmoothLookController.wrapDegrees(yawA - yawB));
    }

    private static void logAimAudit(String kind, BlockPos3i target, AimDecision aim, LocalPlayer player) {
        LOGGER.info(
            "AIM_AUDIT kind={} target={} yawErr={} pitchErr={} settleTicks={} sneak={}",
            kind,
            target.toKeyString(),
            String.format(Locale.ROOT, "%.2f", aim.yawErrorDegrees()),
            String.format(Locale.ROOT, "%.2f", aim.pitchErrorDegrees()),
            aim.settledTicks(),
            player.isShiftKeyDown()
        );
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

    private BodyIntent lookIntent(LocalPlayer player, float targetYaw, float targetPitch, Integer hotbarSlot, boolean sneak) {
        float maxStep = aimConfig.maxLookStepDegrees();
        float yaw = SmoothLookController.stepYaw(player.getYRot(), targetYaw, maxStep);
        float pitch = SmoothLookController.stepPitch(player.getXRot(), targetPitch, maxStep);
        return aimIntent(yaw, pitch, hotbarSlot, sneak);
    }

    private static String formatMissing(Map<String, Integer> missing) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, Integer> entry : missing.entrySet()) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(entry.getKey()).append('x').append(entry.getValue());
        }
        return sb.toString();
    }

    private record ScaffoldSupport(BlockPos3i pos, Face face) {
    }
}
