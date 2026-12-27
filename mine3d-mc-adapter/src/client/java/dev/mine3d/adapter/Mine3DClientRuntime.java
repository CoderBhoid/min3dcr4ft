package dev.mine3d.adapter;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import dev.mine3d.body.AimConfig;
import dev.mine3d.body.AudioThreat;
import dev.mine3d.body.AutonomousBodyController;
import dev.mine3d.body.BodyIntent;
import dev.mine3d.body.BodyInterrupt;
import dev.mine3d.body.BodySnapshot;
import dev.mine3d.body.BodyState;
import dev.mine3d.body.BodyStatusInfo;
import dev.mine3d.body.BodyTickContext;
import dev.mine3d.body.BodyTickResult;
import dev.mine3d.body.BridgeController;
import dev.mine3d.body.BridgeController.BridgeTickInput;
import dev.mine3d.body.BridgeController.BridgeTickOutput;
import dev.mine3d.body.BridgeMode;
import dev.mine3d.body.Goal;
import dev.mine3d.body.HazardProbe;
import dev.mine3d.body.MoveType;
import dev.mine3d.body.NativeAStarPathfinder;
import dev.mine3d.body.PathStep;
import dev.mine3d.body.PathingConstraints;
import dev.mine3d.body.SafetyReflexConfig;
import dev.mine3d.body.SafetyReflexEngine;
import dev.mine3d.body.StuckWatchdog;
import dev.mine3d.bridge.mcp.BlueprintStore;
import dev.mine3d.bridge.mcp.CoreMcpTools;
import dev.mine3d.bridge.mcp.EmbeddedMcpServer;
import dev.mine3d.bridge.mcp.McpServerConfig;
import dev.mine3d.bridge.mcp.McpSessionListener;
import dev.mine3d.bridge.mcp.SseEventHub;
import dev.mine3d.bridge.runtime.BodyStatusSnapshot;
import dev.mine3d.bridge.runtime.BuildProgressSnapshot;
import dev.mine3d.bridge.runtime.LidarRequest;
import dev.mine3d.bridge.runtime.LidarResult;
import dev.mine3d.bridge.runtime.Mine3DWorldBridge;
import dev.mine3d.bridge.runtime.PlayerStatusSnapshot;
import dev.mine3d.bridge.runtime.SessionFocusController;
import dev.mine3d.bridge.spi.AddonRegistry;
import dev.mine3d.bridge.spi.ToolResult;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.CreativeBatchPlanner;
import dev.mine3d.builder.CreativePlan;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.ChatSenderParser;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.EphemeralEventBuffer;
import dev.mine3d.spatial.Facing;
import dev.mine3d.spatial.HazardKind;
import dev.mine3d.spatial.InteractableKind;
import dev.mine3d.spatial.RelativeVec3;
import dev.mine3d.spatial.SpatialMemoryCodec;
import dev.mine3d.spatial.SpatialMemoryStore;
import dev.mine3d.spatial.SpatialWorldSnapshot;
import dev.mine3d.spatial.WorldEvent;
import dev.mine3d.spatial.WorldId;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

public final class Mine3DClientRuntime implements Mine3DWorldBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger(Mine3DMod.MOD_ID + "-runtime");
    private static final int EVENT_BUFFER_CAPACITY = 64;
    private static final int SSE_QUEUE_CAPACITY = 128;
    private static final int MAX_COMMANDS_PER_TICK = 16;
    private static final int SESSION_SWEEP_INTERVAL_TICKS = 100;
    private static final long DISCONNECT_DRAIN_TIMEOUT_MS = 2_000L;
    private static final int AUDIO_THREAT_TTL_TICKS = 60;
    private static final int MAX_AUDIO_THREATS = 64;
    private static final int MAX_DROP_DEPTH = 8;
    private static final int TARGET_FIND_RADIUS = 16;
    private static final int MAX_TARGET_BLOCKS = 64;
    private static final long DROP_ITEM_TIMEOUT_MS = 10_000L;
    private static final long INTERACTION_TIMEOUT_MS = 30_000L;
    private static final double MAX_LOOK_STEP_DEGREES = 20.0;

    private final SpatialMemoryStore spatialStore = new SpatialMemoryStore();
    private final EphemeralEventBuffer eventBuffer = new EphemeralEventBuffer(EVENT_BUFFER_CAPACITY);
    private final SseEventHub sseHub = new SseEventHub(SSE_QUEUE_CAPACITY);
    private final AddonRegistry addonRegistry = new AddonRegistry();
    private final BlueprintStore blueprintStore = new BlueprintStore();
    private final ClientCommandQueue commandQueue = new ClientCommandQueue();
    private final SafetyReflexConfig reflexConfig = SafetyReflexConfig.defaults();
    private AutonomousBodyController bodyController = new AutonomousBodyController();
    private final ClientInputActuator actuator = new ClientInputActuator();
    private final BridgeController bridgeController = new BridgeController();
    private final BlockClassifier bodyClassifier = new BlockClassifier();
    private final BlockPos.MutableBlockPos probePos = new BlockPos.MutableBlockPos();
    private final ArrayDeque<AudioThreat> recentAudioThreats = new ArrayDeque<>();
    private final AtomicBoolean worldReady = new AtomicBoolean(false);
    private final AtomicBoolean soundListenerRegistered = new AtomicBoolean(false);
    private final AtomicReference<WorldId> currentWorldId = new AtomicReference<>();
    private final Mine3DSoundListener soundListener = new Mine3DSoundListener(
        worldReady,
        eventBuffer,
        sseHub,
        this::recordAudioPing
    );

    private volatile BodyStatusSnapshot latestBodyStatus = BodyStatusSnapshot.idle();
    private Goal activeGoal;
    private Goal lastEmittedCompletedGoal;
    private float lastHealth = -1.0f;
    private Mine3DConfig config;
    private SpatialMemoryCodec codec;
    private SessionFocusController focusController;
    private SpatialCapturePipeline capturePipeline;
    private ContainerSyncTracker containerTracker;
    private SurvivalBuildExecutor survivalExecutor;
    private SurvivalInteractionRunner interactionRunner;
    private EmbeddedMcpServer mcpServer;
    private boolean started;
    private long tickCounter;
    private int bridgePlaceAttempts;
    private BlockPos3i lastBridgeTarget;
    private String lastLoggedBridgePhase;
    private Set<String> bridgeWhitelist = Set.of();

    public synchronized void start() {
        if (started) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Path configDir = FabricLoader.getInstance().getConfigDir();
        Path gameDir = FabricLoader.getInstance().getGameDir();

        config = Mine3DConfig.loadOrCreate(configDir);
        bridgeWhitelist = Set.copyOf(config.bridgeBlockWhitelist());
        AimConfig aimConfig = config.toAimConfig();
        PathingConstraints baseConstraints = new PathingConstraints(
            3,
            4096,
            false,
            true,
            config.parkourEnabled(),
            config.bridgingEnabled(),
            20,
            0,
            2,
            config.toBridgeMode()
        );
        bodyController = new AutonomousBodyController(
            new SafetyReflexEngine(reflexConfig),
            new NativeAStarPathfinder(),
            baseConstraints,
            StuckWatchdog.defaults(),
            aimConfig
        );
        McpServerConfig mcpConfig = config.toMcpServerConfig();
        codec = new SpatialMemoryCodec(gameDir.resolve("mine3d").resolve("spatial"));
        focusController = new SessionFocusController(
            config.autoDisablePauseOnLostFocus(),
            () -> mc.options != null && mc.options.pauseOnLostFocus,
            value -> {
                if (mc.options != null) {
                    mc.options.pauseOnLostFocus = value;
                }
            },
            message -> {
                if (mc.player != null) {
                    mc.player.sendSystemMessage(Component.literal(message));
                }
            }
        );

        capturePipeline = new SpatialCapturePipeline(spatialStore, eventBuffer, sseHub, addonRegistry, config);
        capturePipeline.start();
        containerTracker = new ContainerSyncTracker(capturePipeline);
        survivalExecutor = new SurvivalBuildExecutor(
            gameDir.resolve("mine3d").resolve("builds"),
            capturePipeline,
            containerTracker,
            aimConfig,
            config.parkourEnabled()
        );
        interactionRunner = new SurvivalInteractionRunner(containerTracker, aimConfig);

        CreativeBuildExecutor.INSTANCE.setCompletionListener(
            (jobId, blueprintId, dimension, anchor, affectedCells, isUndo, placedBlocks, totalBlocks, failedBlocks) -> mc.execute(() -> {
                if (!worldReady.get() || mc.level == null) {
                    return;
                }
                capturePipeline.applyBuildTag(dimension, blueprintId, anchor, affectedCells, isUndo);
                WorldEvent.BuildCompleted event = new WorldEvent.BuildCompleted(
                    isUndo ? "creative_undo" : "creative",
                    jobId,
                    blueprintId,
                    placedBlocks,
                    totalBlocks,
                    failedBlocks,
                    isUndo,
                    anchor,
                    mc.level.getGameTime()
                );
                eventBuffer.push(event);
                sseHub.publish(event);
            })
        );

        CoreMcpTools.register(addonRegistry, this, mcpConfig, blueprintStore);

        McpSessionListener sessionListener = new McpSessionListener() {
            @Override
            public void onSessionActive() {
                mc.execute(focusController::onSessionActivated);
            }

            @Override
            public void onNoActiveSessions() {
                mc.execute(focusController::onAllSessionsEndedOrDisconnect);
            }
        };

        mcpServer = new EmbeddedMcpServer(mcpConfig, addonRegistry, this, sseHub, sessionListener);
        try {
            mcpServer.start();
            LOGGER.info("Mine3D MCP server listening on http://{}:{}/mcp", mcpConfig.host(), mcpServer.boundPort());
        } catch (RuntimeException e) {
            LOGGER.error("Failed to start Mine3D MCP server on {}:{}", mcpConfig.host(), mcpConfig.port(), e);
        }

        registerEvents();
        started = true;
    }

    private void registerEvents() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> handleJoin(mc));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> handleDisconnect(mc));
        ClientLifecycleEvents.CLIENT_STOPPING.register(this::handleClientStopping);
        ClientTickEvents.END_CLIENT_TICK.register(this::handleEndTick);
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, senderProfile, params, receptionTimestamp) ->
            handleChatEvent(senderProfile, message)
        );
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> handleGameMessageEvent(message));
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (level.isClientSide() && worldReady.get() && hitResult != null && hitResult.getType() == HitResult.Type.BLOCK) {
                BlockState state = level.getBlockState(hitResult.getBlockPos());
                InteractableKind kind = BlockClassifier.interactableKind(state);
                if (BlockClassifier.isContainerKind(kind)) {
                    containerTracker.recordInteraction(
                        BlockClassifier.toBlockPos3i(hitResult.getBlockPos()),
                        kind,
                        BlockClassifier.lookupBlockId(state)
                    );
                }
            }
            return InteractionResult.PASS;
        });
    }

    private void handleJoin(Minecraft mc) {
        worldReady.set(false);
        WorldId worldId = deriveWorldId(mc);
        currentWorldId.set(worldId);

        try {
            Optional<SpatialWorldSnapshot> loaded = codec.load(worldId);
            spatialStore.loadFrom(loaded.orElseGet(() -> new SpatialWorldSnapshot(List.of(), List.of())));
            if (loaded.isPresent()) {
                LOGGER.info("Loaded {} spatial cells for {}", loaded.get().cells().size(), worldId.value());
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Failed to load spatial snapshot for {}: {}", worldId.value(), e.getMessage());
            spatialStore.loadFrom(new SpatialWorldSnapshot(List.of(), List.of()));
        }

        containerTracker.reset();
        capturePipeline.resetForWorld();
        resetBodyState(mc);
        commandQueue.setAccepting(true);
        if (soundListenerRegistered.compareAndSet(false, true)) {
            mc.getSoundManager().addListener(soundListener);
        }
        if (survivalExecutor != null) {
            survivalExecutor.savedBuildSummary(worldId).ifPresent(summary ->
                LOGGER.info("Saved survival build found for {}: {}", worldId.value(), summary)
            );
        }
        worldReady.set(true);
    }

    private void handleDisconnect(Minecraft mc) {
        worldReady.set(false);
        if (survivalExecutor != null) {
            survivalExecutor.saveForDisconnect(mc);
        }
        if (interactionRunner != null) {
            interactionRunner.cancel(mc);
        }
        CreativeBuildExecutor.INSTANCE.clearForDisconnect();
        resetBodyState(mc);
        commandQueue.failAllPending("Disconnected from world");
        if (focusController != null) {
            focusController.onAllSessionsEndedOrDisconnect();
        }
        if (capturePipeline != null) {
            capturePipeline.drainAndReset(DISCONNECT_DRAIN_TIMEOUT_MS);
        }
        WorldId worldId = currentWorldId.getAndSet(null);
        if (worldId != null && codec != null) {
            try {
                codec.save(worldId, spatialStore.snapshot());
                LOGGER.info("Saved {} spatial cells for {}", spatialStore.cellCount(), worldId.value());
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Failed to save spatial snapshot for {}: {}", worldId.value(), e.getMessage());
            }
        }
        if (containerTracker != null) {
            containerTracker.reset();
        }
    }

    private void handleClientStopping(Minecraft mc) {
        CreativeBuildExecutor.INSTANCE.setCompletionListener(null);
        handleDisconnect(mc);
        if (focusController != null) {
            focusController.onAllSessionsEndedOrDisconnect();
        }
        if (soundListenerRegistered.compareAndSet(true, false) && mc.getSoundManager() != null) {
            mc.getSoundManager().removeListener(soundListener);
        }
        if (capturePipeline != null) {
            capturePipeline.stop();
        }
        if (mcpServer != null) {
            mcpServer.stop();
        }
    }

    private void handleEndTick(Minecraft mc) {
        tickCounter++;
        if (mcpServer != null && mcpServer.isRunning() && tickCounter % SESSION_SWEEP_INTERVAL_TICKS == 0) {
            mcpServer.sweepIdleSessions();
        }
        commandQueue.drain(MAX_COMMANDS_PER_TICK);
        if (!worldReady.get() || mc.player == null || mc.level == null) {
            return;
        }
        long gameTime = mc.level.getGameTime();
        WorldId worldId = currentWorldId.get();
        capturePipeline.tick(mc, gameTime, worldId != null ? worldId.value() : "unknown");
        containerTracker.tick(mc, gameTime);
        tickBodyController(mc, gameTime);
    }

    private void tickBodyController(Minecraft mc, long gameTime) {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) {
            return;
        }
        float currentHealth = player.getHealth();
        double recentDamageTaken = lastHealth >= 0.0f ? Math.max(0.0, lastHealth - currentHealth) : 0.0;
        lastHealth = currentHealth;

        BlockPos3i playerPos = BlockClassifier.toBlockPos3i(player.blockPosition());
        Facing facing = BlockClassifier.facingFromDirection(player.getDirection());
        BodyStatusInfo preStatus = bodyController.status();
        boolean buildingActive = survivalExecutor != null && survivalExecutor.hasActiveBuild();
        boolean interactingActive = interactionRunner != null && interactionRunner.hasActiveJob();
        PathStep activeStep = (!buildingActive && !interactingActive) ? bodyController.currentStep() : null;
        boolean isBridging = activeStep != null && activeStep.moveType() == MoveType.BRIDGE_STEP;
        boolean isJumping = activeStep != null && activeStep.moveType() == MoveType.JUMP_GAP;
        boolean survivalJumpGap = buildingActive && survivalExecutor.isCurrentStepJumpGap();
        BlockPos3i activeWaypoint = buildingActive ? survivalExecutor.currentWaypoint() : preStatus.currentWaypoint();
        BlockPos3i proposedNextStep = computeProposedNextStep(playerPos, facing, activeWaypoint);
        boolean movingHorizontallyToWaypoint = activeWaypoint != null
            && (activeWaypoint.x() != playerPos.x() || activeWaypoint.z() != playerPos.z());
        int proposedDropDepth = ((buildingActive && (!movingHorizontallyToWaypoint || !player.onGround() || survivalJumpGap))
            || isBridging
            || isJumping)
            ? 0
            : computeProposedDropDepth(level, proposedNextStep);
        List<HazardProbe> localHazards = scanLocalHazards(level, playerPos, proposedNextStep);

        Inventory inventory = player.getInventory();
        Integer foodHotbarSlot = null;
        boolean hasWaterBucket = false;
        Map<String, Integer> inventoryCounts = new HashMap<>();
        Set<String> gatherKeys = activeGoal instanceof Goal.GatherMaterials gather
            ? gather.itemCounts().keySet()
            : Set.of();

        int invSize = inventory.getContainerSize();
        for (int i = 0; i < invSize; i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (i < 9 && foodHotbarSlot == null && stack.has(DataComponents.FOOD)) {
                foodHotbarSlot = i;
            }
            if (!hasWaterBucket && stack.getItem() == Items.WATER_BUCKET) {
                hasWaterBucket = true;
            }
            String itemId = bodyClassifier.itemId(stack.getItem());
            inventoryCounts.merge(itemId, stack.getCount(), Integer::sum);
            for (String gatherKey : gatherKeys) {
                if (!gatherKey.equals(itemId) && BlockTargetFinder.matchesItemPattern(stack, gatherKey, bodyClassifier)) {
                    inventoryCounts.merge(gatherKey, stack.getCount(), Integer::sum);
                }
            }
        }

        if (foodHotbarSlot == null
            && (player.getFoodData().getFoodLevel() <= reflexConfig.autoEatFoodThreshold()
                || currentHealth <= reflexConfig.autoEatHealthThreshold())
            && player.containerMenu == player.inventoryMenu) {
            foodHotbarSlot = InventoryOps.ensureFoodInHotbar(mc, player, -1);
        }

        boolean hasShield = player.getMainHandItem().getItem() == Items.SHIELD
            || player.getOffhandItem().getItem() == Items.SHIELD;
        boolean hasFeatherFalling = hasFeatherFallingBoots(player);

        BodySnapshot bodySnapshot = new BodySnapshot(
            playerPos,
            facing,
            currentHealth,
            player.getMaxHealth(),
            player.getFoodData().getFoodLevel(),
            player.getAirSupply(),
            player.getMaxAirSupply(),
            player.isUnderWater(),
            hasWaterBucket,
            hasFeatherFalling,
            foodHotbarSlot != null,
            hasShield,
            recentDamageTaken,
            proposedNextStep,
            proposedDropDepth,
            localHazards,
            gameTime
        );

        Map<String, BlockPos3i> visibleEntityPositions = new HashMap<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == null || entity == player || !entity.isAlive()) {
                continue;
            }
            visibleEntityPositions.put(entity.getStringUUID(), BlockClassifier.toBlockPos3i(entity.blockPosition()));
        }

        List<BlockPos3i> nearbyTargetBlocks = List.of();
        if (activeGoal instanceof Goal.GatherMaterials gather
            && preStatus.state() != BodyState.IDLE
            && preStatus.state() != BodyState.COMPLETED
            && preStatus.state() != BodyState.INTERRUPTED) {
            DimensionId dimension = new DimensionId(level.dimension().identifier().toString());
            nearbyTargetBlocks = BlockTargetFinder.findTargets(
                level,
                spatialStore,
                dimension,
                playerPos,
                gather.itemCounts().keySet(),
                TARGET_FIND_RADIUS,
                MAX_TARGET_BLOCKS,
                bodyClassifier
            );
        }

        BodyTickContext ctx = new BodyTickContext(
            player.getX(),
            player.getY(),
            player.getZ(),
            player.getYRot(),
            player.getXRot(),
            player.onGround(),
            player.isInWater(),
            foodHotbarSlot,
            visibleEntityPositions,
            inventoryCounts,
            nearbyTargetBlocks,
            MAX_LOOK_STEP_DEGREES
        );

        PathingConstraints liveConstraints = new PathingConstraints(
            3,
            4096,
            false,
            true,
            config.parkourEnabled(),
            config.bridgingEnabled(),
            player.getFoodData().getFoodLevel(),
            InventoryOps.countExpendableBridgeBlocks(player, bridgeWhitelist),
            2,
            config.toBridgeMode()
        );
        List<AudioThreat> activeThreats = collectActiveAudioThreats(gameTime);
        AdapterWalkabilityGrid walkabilityGrid = new AdapterWalkabilityGrid(level);
        BodyTickResult result = bodyController.tick(bodySnapshot, activeThreats, walkabilityGrid, ctx, liveConstraints);
        boolean bridgeActivePath = false;
        if (result.status().state() == BodyState.REFLEX_OVERRIDE) {
            resetBridgeState();
            if (survivalExecutor != null) {
                survivalExecutor.onReflexPreempt(mc);
            }
            if (interactionRunner != null) {
                interactionRunner.onReflexPreempt(mc);
            }
            BodyIntent reflexIntent = isBridging ? withSneak(result.intent()) : result.intent();
            actuator.apply(mc, reflexIntent);
        } else if (survivalExecutor != null && survivalExecutor.hasActiveBuild()) {
            resetBridgeState();
            Optional<BodyIntent> buildIntent = survivalExecutor.tick(
                mc,
                gameTime,
                walkabilityGrid,
                spatialStore,
                eventBuffer,
                sseHub
            );
            actuator.apply(mc, buildIntent.orElse(BodyIntent.IDLE));
        } else if (interactionRunner != null && interactionRunner.hasActiveJob()) {
            resetBridgeState();
            Optional<BodyIntent> interactIntent = interactionRunner.tick(
                mc,
                gameTime,
                walkabilityGrid,
                spatialStore,
                eventBuffer,
                sseHub
            );
            actuator.apply(mc, interactIntent.orElse(BodyIntent.IDLE));
        } else {
            PathStep postStep = bodyController.currentStep();
            if (postStep != null && postStep.moveType() == MoveType.BRIDGE_STEP) {
                bridgeActivePath = true;
                tickBridgeStep(mc, player, level, postStep, gameTime);
            } else {
                resetBridgeState();
                actuator.apply(mc, result.intent());
            }
        }
        latestBodyStatus = toSnapshot(bridgeActivePath ? bodyController.status() : result.status());

        if (activeGoal != null
            && lastEmittedCompletedGoal != activeGoal
            && (preStatus.state() == BodyState.ACTIVE || preStatus.state() == BodyState.REFLEX_OVERRIDE)
            && result.status().state() == BodyState.COMPLETED) {
            lastEmittedCompletedGoal = activeGoal;
            String goalType = goalTypeName(activeGoal);
            String summary = result.status().goalSummary() != null && !result.status().goalSummary().isBlank()
                ? result.status().goalSummary()
                : goalType;
            WorldEvent.GoalCompleted event = new WorldEvent.GoalCompleted(goalType, summary, playerPos, gameTime);
            eventBuffer.push(event);
            sseHub.publish(event);
        }

        for (BodyInterrupt interrupt : result.interrupts()) {
            BlockPos3i pos = interrupt.pos() != null ? interrupt.pos() : playerPos;
            WorldEvent.ReflexInterrupt event = new WorldEvent.ReflexInterrupt(
                interrupt.reason(),
                pos,
                interrupt.suggestedDetour(),
                interrupt.tick()
            );
            eventBuffer.push(event);
            sseHub.publish(event);
        }
    }

    private void handleChatEvent(GameProfile senderProfile, Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (!worldReady.get() || mc.level == null || message == null) {
            return;
        }
        String sender = senderProfile != null && senderProfile.name() != null && !senderProfile.name().isBlank()
            ? senderProfile.name()
            : "unknown";
        boolean isSelf = mc.player != null
            && ((senderProfile != null && senderProfile.id() != null && senderProfile.id().equals(mc.player.getUUID()))
                || sender.equalsIgnoreCase(mc.player.getGameProfile().name()));
        WorldEvent.ChatMessage event = new WorldEvent.ChatMessage(sender, message.getString(), mc.level.getGameTime(), isSelf);
        eventBuffer.push(event);
        sseHub.publish(event);
    }

    private void handleGameMessageEvent(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (!worldReady.get() || mc.level == null || message == null) {
            return;
        }
        String selfName = mc.player != null ? mc.player.getGameProfile().name() : null;
        ChatSenderParser.ParsedChat parsed = ChatSenderParser.parseGameMessage(message.getString(), selfName);
        WorldEvent.ChatMessage event = new WorldEvent.ChatMessage(parsed.sender(), parsed.text(), mc.level.getGameTime(), parsed.isSelf());
        eventBuffer.push(event);
        sseHub.publish(event);
    }

    @Override
    public boolean isWorldReady() {
        return worldReady.get();
    }

    @Override
    public Optional<WorldId> currentWorldId() {
        return Optional.ofNullable(currentWorldId.get());
    }

    @Override
    public Optional<EgoView> currentEgoView() {
        return capturePipeline == null ? Optional.empty() : capturePipeline.latestEgoView();
    }

    @Override
    public Optional<PlayerStatusSnapshot> currentStatus() {
        return capturePipeline == null ? Optional.empty() : capturePipeline.latestStatus();
    }

    @Override
    public SpatialMemoryStore spatialStore() {
        return spatialStore;
    }

    @Override
    public EphemeralEventBuffer eventBuffer() {
        return eventBuffer;
    }

    @Override
    public CompletableFuture<LidarResult> lidarScan(LidarRequest request) {
        Objects.requireNonNull(request, "request");
        if (!worldReady.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("World is not ready"));
        }
        request.validateWithin(config.maxLidarRays(), config.maxLidarDistance());
        return commandQueue.submit(() -> {
            Minecraft mc = Minecraft.getInstance();
            if (!worldReady.get() || mc.player == null || mc.level == null) {
                throw new IllegalStateException("Disconnected from world");
            }
            return LidarScanner.scan(mc.level, mc.player, request);
        });
    }

    @Override
    public CompletableFuture<Void> sendChat(String sanitizedMessage) {
        Objects.requireNonNull(sanitizedMessage, "sanitizedMessage");
        if (!worldReady.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("World is not ready"));
        }
        return commandQueue.submit(() -> {
            Minecraft mc = Minecraft.getInstance();
            ClientPacketListener connection = mc.getConnection();
            if (!worldReady.get() || connection == null) {
                throw new IllegalStateException("Disconnected from world");
            }
            if (sanitizedMessage.startsWith("/")) {
                connection.sendCommand(sanitizedMessage.substring(1));
            } else {
                connection.sendChat(sanitizedMessage);
            }
            return null;
        });
    }

    @Override
    public ToolResult submitGoal(Goal goal) {
        Objects.requireNonNull(goal, "goal");
        if (goal instanceof Goal.BuildBlueprint) {
            return ToolResult.failure("BuildBlueprint goals are not supported in M3", "UNSUPPORTED_IN_M3");
        }
        boolean idleGuard = goal instanceof Goal.IdleGuard;
        if (!idleGuard && !worldReady.get()) {
            return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread()) {
            if (!idleGuard && (!worldReady.get() || mc.level == null)) {
                return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
            }
            BodyStatusSnapshot snapshot = applyGoalOnClientThread(mc, goal, idleGuard);
            return ToolResult.success("Goal accepted", bodyStatusJson(snapshot).toString());
        }
        CompletableFuture<BodyStatusSnapshot> future;
        if (!worldReady.get()) {
            CompletableFuture<BodyStatusSnapshot> direct = new CompletableFuture<>();
            mc.execute(() -> {
                try {
                    direct.complete(applyGoalOnClientThread(mc, goal, true));
                } catch (Throwable t) {
                    direct.completeExceptionally(t);
                }
            });
            future = direct;
        } else {
            future = commandQueue.submit(() -> {
                Minecraft client = Minecraft.getInstance();
                if (!idleGuard && (!worldReady.get() || client.level == null)) {
                    throw new IllegalStateException("Disconnected from world");
                }
                return applyGoalOnClientThread(client, goal, idleGuard);
            });
        }
        long timeoutMs = config != null ? config.commandTimeoutMs() : DISCONNECT_DRAIN_TIMEOUT_MS;
        try {
            BodyStatusSnapshot snapshot = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            return ToolResult.success("Goal accepted", bodyStatusJson(snapshot).toString());
        } catch (TimeoutException e) {
            return ToolResult.failure("Goal submission timed out", "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.failure("Goal submission interrupted", "INTERRUPTED");
        } catch (ExecutionException e) {
            return ToolResult.failure("Goal submission failed: " + e.getCause().getMessage(), "GOAL_FAILED");
        }
    }

    @Override
    public ToolResult stopAction() {
        Minecraft mc = Minecraft.getInstance();
        Runnable stopTask = () -> {
            activeGoal = null;
            lastEmittedCompletedGoal = null;
            resetBridgeState();
            bodyController.stop();
            if (survivalExecutor != null) {
                survivalExecutor.cancel(mc);
            }
            if (interactionRunner != null) {
                interactionRunner.cancel(mc);
            }
            actuator.releaseAll(mc);
            latestBodyStatus = BodyStatusSnapshot.idle();
        };
        if (mc.isSameThread()) {
            stopTask.run();
        } else {
            CompletableFuture<Void> future = new CompletableFuture<>();
            mc.execute(() -> {
                try {
                    stopTask.run();
                    future.complete(null);
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
            long timeoutMs = config != null ? config.commandTimeoutMs() : DISCONNECT_DRAIN_TIMEOUT_MS;
            try {
                future.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                latestBodyStatus = BodyStatusSnapshot.idle();
                return ToolResult.failure("Stop action timed out", "TIMEOUT");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ToolResult.failure("Stop action interrupted", "INTERRUPTED");
            } catch (ExecutionException e) {
                return ToolResult.failure("Stop action failed: " + e.getCause().getMessage(), "STOP_FAILED");
            }
        }
        JsonObject payload = bodyStatusJson(latestBodyStatus);
        payload.addProperty("stopped", true);
        return ToolResult.success("Action stopped", payload.toString());
    }

    @Override
    public ToolResult equipItem(String itemId, String hand) {
        return runOnClientThread("Equip item", mc -> InventoryOps.equipItem(mc, mc.player, itemId, hand));
    }

    @Override
    public ToolResult equipArmor(boolean autoBest, String itemId) {
        return runOnClientThread("Equip armor", mc -> InventoryOps.equipArmor(mc, mc.player, autoBest, itemId));
    }

    @Override
    public ToolResult dropItem(String itemId, int count, String towardPlayer) {
        return runAsyncInteraction(
            "Drop item",
            DROP_ITEM_TIMEOUT_MS,
            mc -> interactionRunner.startDropItem(mc, itemId, count, towardPlayer)
        );
    }

    @Override
    public ToolResult chestTransfer(BlockPos3i pos, String action, String itemId, int count) {
        return runAsyncInteraction(
            "Chest transfer",
            INTERACTION_TIMEOUT_MS,
            mc -> interactionRunner.startChestTransfer(mc, pos, action, itemId, count)
        );
    }

    @Override
    public ToolResult craftItem(String itemId, int count, boolean useNearbyTable) {
        return runAsyncInteraction(
            "Craft item",
            INTERACTION_TIMEOUT_MS,
            mc -> interactionRunner.startCraftItem(mc, spatialStore, itemId, count, useNearbyTable)
        );
    }

    private ToolResult runAsyncInteraction(
        String label,
        long timeoutMs,
        Function<Minecraft, CompletableFuture<ToolResult>> starter
    ) {
        if (!worldReady.get() || interactionRunner == null) {
            return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread()) {
            return ToolResult.failure("Cannot block client thread awaiting " + label, "CLIENT_THREAD_BLOCKED");
        }
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        CompletableFuture<CompletableFuture<ToolResult>> startFuture = commandQueue.submit(() -> {
            Minecraft client = Minecraft.getInstance();
            if (!worldReady.get() || client.player == null || client.level == null) {
                return CompletableFuture.completedFuture(ToolResult.failure("World is not ready", "WORLD_NOT_READY"));
            }
            if (survivalExecutor != null && survivalExecutor.hasActiveBuild()) {
                return CompletableFuture.completedFuture(
                    ToolResult.failure("A survival build is currently active", "BUSY_WITH_BUILD")
                );
            }
            return starter.apply(client);
        });
        CompletableFuture<ToolResult> jobFuture;
        try {
            long startWaitMs = Math.max(1L, Math.min(
                config != null ? config.commandTimeoutMs() : DISCONNECT_DRAIN_TIMEOUT_MS,
                TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
            ));
            jobFuture = startFuture.get(startWaitMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            startFuture.cancel(false);
            return ToolResult.failure(label + " timed out starting", "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            startFuture.cancel(false);
            return ToolResult.failure(label + " interrupted", "INTERRUPTED");
        } catch (ExecutionException e) {
            return ToolResult.failure(label + " failed: " + e.getCause().getMessage(), "INTERACTION_FAILED");
        }
        try {
            long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
            return jobFuture.get(remainingMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            mc.execute(() -> {
                if (interactionRunner != null) {
                    interactionRunner.cancel(mc);
                }
            });
            return ToolResult.failure(label + " timed out", "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            mc.execute(() -> {
                if (interactionRunner != null) {
                    interactionRunner.cancel(mc);
                }
            });
            return ToolResult.failure(label + " interrupted", "INTERRUPTED");
        } catch (ExecutionException e) {
            return ToolResult.failure(label + " failed: " + e.getCause().getMessage(), "INTERACTION_FAILED");
        }
    }

    @Override
    public BodyStatusSnapshot bodyStatus() {
        return latestBodyStatus;
    }

    @Override
    public ToolResult executeCreativeBlueprint(Blueprint blueprint, BlockPos3i anchor) {
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(anchor, "anchor");
        return runWithCreativeAuthority("Creative build", (integrated, serverLevel) -> {
            DimensionId dimension = new DimensionId(serverLevel.dimension().identifier().toString());
            CreativePlan plan = CreativeBatchPlanner.plan(blueprint, dimension, anchor);
            return CreativeBuildExecutor.INSTANCE.submitPlan(integrated, serverLevel, plan);
        });
    }

    @Override
    public ToolResult executeSurvivalBlueprint(Blueprint blueprint, BlockPos3i anchor) {
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(anchor, "anchor");
        return runOnClientThread("Survival build", mc -> {
            WorldId worldId = currentWorldId.get();
            if (worldId == null || mc.player == null || mc.level == null) {
                return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
            }
            DimensionId dimension = new DimensionId(mc.level.dimension().identifier().toString());
            return survivalExecutor.start(mc, worldId, dimension, blueprint, anchor);
        });
    }

    @Override
    public ToolResult resumeSurvivalBuild() {
        return runOnClientThread("Survival resume", mc -> {
            WorldId worldId = currentWorldId.get();
            if (worldId == null || mc.player == null || mc.level == null) {
                return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
            }
            return survivalExecutor.resume(mc, worldId);
        });
    }

    @Override
    public ToolResult undoLastCreativeBuild() {
        return runWithCreativeAuthority(
            "Creative undo",
            (integrated, serverLevel) -> CreativeBuildExecutor.INSTANCE.submitUndo(integrated)
        );
    }

    @Override
    public BuildProgressSnapshot buildProgress() {
        if (survivalExecutor != null) {
            return survivalExecutor.progress().orElseGet(CreativeBuildExecutor.INSTANCE::progress);
        }
        return CreativeBuildExecutor.INSTANCE.progress();
    }

    private ToolResult runOnClientThread(String label, Function<Minecraft, ToolResult> action) {
        if (!worldReady.get() || survivalExecutor == null) {
            return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread()) {
            if (!worldReady.get() || mc.player == null || mc.level == null) {
                return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
            }
            return action.apply(mc);
        }
        CompletableFuture<ToolResult> future = commandQueue.submit(() -> {
            Minecraft client = Minecraft.getInstance();
            if (!worldReady.get() || client.player == null || client.level == null) {
                return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
            }
            return action.apply(client);
        });
        long timeoutMs = config != null ? config.commandTimeoutMs() : DISCONNECT_DRAIN_TIMEOUT_MS;
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return ToolResult.failure(label + " timed out", "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.failure(label + " interrupted", "INTERRUPTED");
        } catch (ExecutionException e) {
            return ToolResult.failure(label + " failed: " + e.getCause().getMessage(), "SURVIVAL_FAILED");
        }
    }

    @Override
    public Path schematicsDirectory() {
        return FabricLoader.getInstance().getGameDir().resolve("mine3d").resolve("schematics");
    }

    private ToolResult runWithCreativeAuthority(String label, CreativeAuthorityAction action) {
        if (!worldReady.get()) {
            return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
        }
        Minecraft mc = Minecraft.getInstance();
        long timeoutMs = config != null ? config.commandTimeoutMs() : DISCONNECT_DRAIN_TIMEOUT_MS;
        AuthorityTarget target;
        try {
            target = resolveAuthorityTarget(mc, timeoutMs);
        } catch (TimeoutException e) {
            return ToolResult.failure(label + " timed out", "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.failure(label + " interrupted", "INTERRUPTED");
        } catch (ExecutionException e) {
            return ToolResult.failure(label + " failed: " + e.getCause().getMessage(), "CREATIVE_FAILED");
        }

        if (target == null) {
            return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
        }
        if (target.server() == null) {
            return ToolResult.failure(
                "Creative instant builds require integrated server authority",
                "CREATIVE_AUTHORITY_UNAVAILABLE"
            );
        }

        IntegratedServer integrated = target.server();
        if (integrated.isSameThread()) {
            return invokeWithServerAuthority(integrated, target.dimensionKey(), target.playerId(), action);
        }
        try {
            return integrated.submit(() ->
                invokeWithServerAuthority(integrated, target.dimensionKey(), target.playerId(), action)
            ).get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return ToolResult.failure(label + " timed out", "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.failure(label + " interrupted", "INTERRUPTED");
        } catch (ExecutionException e) {
            return ToolResult.failure(label + " failed: " + e.getCause().getMessage(), "CREATIVE_FAILED");
        }
    }

    private AuthorityTarget resolveAuthorityTarget(Minecraft mc, long timeoutMs)
        throws ExecutionException, InterruptedException, TimeoutException {
        if (mc.isSameThread()) {
            return readAuthorityTarget(mc);
        }
        CompletableFuture<AuthorityTarget> future = new CompletableFuture<>();
        mc.execute(() -> {
            try {
                future.complete(readAuthorityTarget(mc));
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future.get(timeoutMs, TimeUnit.MILLISECONDS);
    }

    private AuthorityTarget readAuthorityTarget(Minecraft mc) {
        if (!worldReady.get() || mc.level == null || mc.player == null) {
            return null;
        }
        return new AuthorityTarget(mc.getSingleplayerServer(), mc.level.dimension(), mc.player.getUUID());
    }

    private static ToolResult invokeWithServerAuthority(
        IntegratedServer integrated,
        ResourceKey<Level> dimensionKey,
        UUID playerId,
        CreativeAuthorityAction action
    ) {
        ServerLevel serverLevel = integrated.getLevel(dimensionKey);
        if (serverLevel == null) {
            return ToolResult.failure("Target server dimension is unavailable", "DIMENSION_NOT_LOADED");
        }
        ServerPlayer serverPlayer = integrated.getPlayerList().getPlayer(playerId);
        if (serverPlayer == null || !serverPlayer.isCreative()) {
            return ToolResult.failure("Creative mode permission required", "PERMISSION_DENIED");
        }
        return action.execute(integrated, serverLevel);
    }

    @FunctionalInterface
    private interface CreativeAuthorityAction {
        ToolResult execute(IntegratedServer integrated, ServerLevel serverLevel);
    }

    private record AuthorityTarget(IntegratedServer server, ResourceKey<Level> dimensionKey, UUID playerId) {
    }

    private BodyStatusSnapshot applyGoalOnClientThread(Minecraft mc, Goal goal, boolean idleGuard) {
        long gameTime = mc.level != null ? mc.level.getGameTime() : 0L;
        activeGoal = goal;
        lastEmittedCompletedGoal = null;
        bodyController.setGoal(goal, gameTime);
        if (idleGuard) {
            actuator.releaseAll(mc);
        }
        BodyStatusSnapshot snapshot = toSnapshot(bodyController.status());
        latestBodyStatus = snapshot;
        return snapshot;
    }

    private void resetBodyState(Minecraft mc) {
        activeGoal = null;
        lastEmittedCompletedGoal = null;
        resetBridgeState();
        bodyController.stop();
        actuator.releaseAll(mc);
        latestBodyStatus = BodyStatusSnapshot.idle();
        lastHealth = -1.0f;
        synchronized (recentAudioThreats) {
            recentAudioThreats.clear();
        }
    }

    private void resetBridgeState() {
        bridgeController.reset();
        bridgePlaceAttempts = 0;
        lastBridgeTarget = null;
        lastLoggedBridgePhase = null;
    }

    private void tickBridgeStep(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        PathStep bridgeStep,
        long gameTime
    ) {
        BlockPos3i foothold = bridgeStep.supportPos();
        BlockPos3i targetBlock = bridgeStep.pos().add(0, -1, 0);
        if (!targetBlock.equals(lastBridgeTarget)) {
            lastBridgeTarget = targetBlock;
            bridgePlaceAttempts = 0;
            lastLoggedBridgePhase = null;
        }
        int bridgeSlot = InventoryOps.ensureBridgeBlockInHotbar(mc, player, bridgeWhitelist);
        boolean hasBridgeBlock = bridgeSlot >= 0;

        int dx = targetBlock.x() - foothold.x();
        int dz = targetBlock.z() - foothold.z();
        Direction clickFace = cardinalDirection(dx, dz);
        Vec3 hitVec = new Vec3(
            foothold.x() + 0.5 + 0.5 * dx,
            foothold.y() + 0.5,
            foothold.z() + 0.5 + 0.5 * dz
        );
        boolean targetSolidNow = LineOfSightChecker.isSolidSupport(level, targetBlock);
        boolean supportSolidNow = LineOfSightChecker.isSolidSupport(level, foothold);
        LineOfSightChecker.RayCheck los = LineOfSightChecker.checkPlacement(
            level,
            player,
            player.getEyePosition(),
            foothold,
            clickFace,
            hitVec
        );
        BridgeTickOutput out = bridgeController.tick(new BridgeTickInput(
            foothold,
            targetBlock,
            bridgeStep.bridgeMode(),
            player.getX(),
            player.getY(),
            player.getZ(),
            player.getYRot(),
            player.getXRot(),
            player.onGround(),
            player.isShiftKeyDown(),
            targetSolidNow,
            supportSolidNow,
            los.clear(),
            hasBridgeBlock,
            config.toAimConfig(),
            config.bridgeHumanJitterTicks()
        ));

        if (!out.phase().equals(lastLoggedBridgePhase)) {
            lastLoggedBridgePhase = out.phase();
            LOGGER.info(
                "BRIDGE_STATE mode={} phase={} target={} sneak={} pos=({},{},{})",
                bridgeStep.bridgeMode().name(),
                out.phase(),
                targetBlock.toKeyString(),
                out.intent().sneak(),
                String.format(Locale.ROOT, "%.2f", player.getX()),
                String.format(Locale.ROOT, "%.2f", player.getY()),
                String.format(Locale.ROOT, "%.2f", player.getZ())
            );
        }

        if (out.outOfBlocks()) {
            WorldEvent.ReflexInterrupt event = new WorldEvent.ReflexInterrupt(
                "MISSING_MATERIALS",
                targetBlock,
                false,
                gameTime
            );
            eventBuffer.push(event);
            sseHub.publish(event);
            activeGoal = null;
            lastEmittedCompletedGoal = null;
            resetBridgeState();
            bodyController.stop();
            actuator.apply(mc, withSneak(out.intent()));
            return;
        }

        if (out.shouldPlaceBlock() && mc.gameMode != null) {
            if (supportSolidNow && los.clear() && !targetSolidNow && player.isShiftKeyDown() && bridgeSlot >= 0) {
                bridgePlaceAttempts++;
                if (bridgePlaceAttempts > 10) {
                    WorldEvent.ReflexInterrupt event = new WorldEvent.ReflexInterrupt(
                        "PLACEMENT_RETRY_EXHAUSTED",
                        targetBlock,
                        false,
                        gameTime
                    );
                    eventBuffer.push(event);
                    sseHub.publish(event);
                    activeGoal = null;
                    lastEmittedCompletedGoal = null;
                    resetBridgeState();
                    bodyController.stop();
                    actuator.apply(mc, withSneak(out.intent()));
                    return;
                }
                player.getInventory().setSelectedSlot(bridgeSlot);
                BlockPos mcFoothold = new BlockPos(foothold.x(), foothold.y(), foothold.z());
                String kind = bridgeStep.bridgeMode() == BridgeMode.SAFE_SNEAK ? "bridge_safe_sneak" : "bridge_ninja";
                String supportBlock = level.isOutsideBuildHeight(foothold.y())
                    || !level.hasChunk(foothold.chunkX(), foothold.chunkZ())
                    ? "unloaded"
                    : BlockClassifier.lookupBlockId(level.getBlockState(mcFoothold));
                LOGGER.info(
                    "AIM_AUDIT kind={} target={} yawErr={} pitchErr={} settleTicks={} sneak={} supportBlock={} supportSolid={} losClear={} occluderBlock={}",
                    kind,
                    targetBlock.toKeyString(),
                    String.format(Locale.ROOT, "%.2f", out.aim().yawErrorDegrees()),
                    String.format(Locale.ROOT, "%.2f", out.aim().pitchErrorDegrees()),
                    out.aim().settledTicks(),
                    player.isShiftKeyDown(),
                    supportBlock,
                    supportSolidNow,
                    los.clear(),
                    los.occluderBlock()
                );
                mc.gameMode.useItemOn(
                    player,
                    InteractionHand.MAIN_HAND,
                    new BlockHitResult(hitVec, clickFace, mcFoothold, false)
                );
                player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
            }
        }

        if (out.stepCompleted()) {
            LOGGER.info("BRIDGE_STEP_DONE target={}", targetBlock.toKeyString());
            bodyController.advancePastCurrentStep();
            resetBridgeState();
        }

        BodyIntent finalIntent = out.intent();
        if (bridgeSlot >= 0 && finalIntent.selectHotbarSlot() == null) {
            finalIntent = withHotbarSlot(finalIntent, bridgeSlot);
        }
        actuator.apply(mc, finalIntent);
    }

    private static Direction cardinalDirection(int dx, int dz) {
        if (dx > 0) {
            return Direction.EAST;
        }
        if (dx < 0) {
            return Direction.WEST;
        }
        if (dz > 0) {
            return Direction.SOUTH;
        }
        return Direction.NORTH;
    }

    private static BodyIntent withSneak(BodyIntent intent) {
        if (intent.sneak()) {
            return intent;
        }
        return new BodyIntent(
            intent.forward(),
            intent.backward(),
            intent.left(),
            intent.right(),
            intent.jump(),
            true,
            intent.sprint(),
            intent.useItem(),
            intent.selectHotbarSlot(),
            intent.breakBlockPos(),
            intent.targetYaw(),
            intent.targetPitch(),
            intent.releaseAll()
        );
    }

    private static BodyIntent withHotbarSlot(BodyIntent intent, int slot) {
        return new BodyIntent(
            intent.forward(),
            intent.backward(),
            intent.left(),
            intent.right(),
            intent.jump(),
            intent.sneak(),
            intent.sprint(),
            intent.useItem(),
            slot,
            intent.breakBlockPos(),
            intent.targetYaw(),
            intent.targetPitch(),
            intent.releaseAll()
        );
    }

    private void recordAudioPing(WorldEvent.AudioPing ping) {
        RelativeVec3 dir = directionToRelativeVec(ping.relativeDirection());
        AudioThreat threat = new AudioThreat(ping.soundId(), dir, ping.distance(), ping.tick());
        synchronized (recentAudioThreats) {
            while (recentAudioThreats.size() >= MAX_AUDIO_THREATS) {
                recentAudioThreats.pollFirst();
            }
            recentAudioThreats.addLast(threat);
        }
    }

    private List<AudioThreat> collectActiveAudioThreats(long gameTime) {
        synchronized (recentAudioThreats) {
            recentAudioThreats.removeIf(t -> gameTime - t.tick() > AUDIO_THREAT_TTL_TICKS || t.tick() > gameTime);
            return recentAudioThreats.isEmpty() ? List.of() : new ArrayList<>(recentAudioThreats);
        }
    }

    private static BlockPos3i computeProposedNextStep(BlockPos3i playerPos, Facing facing, BlockPos3i waypoint) {
        if (waypoint != null) {
            int dx = waypoint.x() - playerPos.x();
            int dz = waypoint.z() - playerPos.z();
            if (dx != 0 || dz != 0) {
                if (Math.abs(dx) >= Math.abs(dz)) {
                    return playerPos.add(Integer.signum(dx), 0, 0);
                }
                return playerPos.add(0, 0, Integer.signum(dz));
            }
        }
        return facing.toAbsolute(playerPos, new RelativeVec3(1, 0, 0));
    }

    private int computeProposedDropDepth(ClientLevel level, BlockPos3i stepPos) {
        int x = stepPos.x();
        int z = stepPos.z();
        if (!level.hasChunk(x >> 4, z >> 4)) {
            return MAX_DROP_DEPTH;
        }
        if (!level.isOutsideBuildHeight(stepPos.y())) {
            probePos.set(x, stepPos.y(), z);
            if (BlockClassifier.isSolid(level.getBlockState(probePos), level, probePos)) {
                return 0;
            }
        }
        int depth = 0;
        for (int i = 1; i <= MAX_DROP_DEPTH; i++) {
            int y = stepPos.y() - i;
            if (level.isOutsideBuildHeight(y)) {
                return MAX_DROP_DEPTH;
            }
            probePos.set(x, y, z);
            BlockState state = level.getBlockState(probePos);
            if (BlockClassifier.isSolid(state, level, probePos) || !state.getFluidState().isEmpty()) {
                return depth;
            }
            depth++;
        }
        return depth;
    }

    private List<HazardProbe> scanLocalHazards(ClientLevel level, BlockPos3i playerPos, BlockPos3i proposedNextStep) {
        List<HazardProbe> probes = new ArrayList<>();
        Set<BlockPos3i> visited = new HashSet<>();
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    checkHazardCell(level, playerPos.x() + dx, playerPos.y() + dy, playerPos.z() + dz, visited, probes);
                }
            }
        }
        for (int i = -1; i <= MAX_DROP_DEPTH; i++) {
            checkHazardCell(level, proposedNextStep.x(), proposedNextStep.y() - i, proposedNextStep.z(), visited, probes);
        }
        return probes;
    }

    private void checkHazardCell(
        ClientLevel level,
        int x,
        int y,
        int z,
        Set<BlockPos3i> visited,
        List<HazardProbe> probes
    ) {
        if (level.isOutsideBuildHeight(y) || !level.hasChunk(x >> 4, z >> 4)) {
            return;
        }
        BlockPos3i pos = new BlockPos3i(x, y, z);
        if (!visited.add(pos)) {
            return;
        }
        probePos.set(x, y, z);
        BlockState state = level.getBlockState(probePos);
        HazardKind kind = BlockClassifier.hazardKind(state, state.getFluidState());
        if (kind != null) {
            probes.add(new HazardProbe(pos, kind));
        }
    }

    private static boolean hasFeatherFallingBoots(LocalPlayer player) {
        ItemStack boots = player.getItemBySlot(EquipmentSlot.FEET);
        if (boots.isEmpty()) {
            return false;
        }
        ItemEnchantments enchantments = boots.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        for (Holder<Enchantment> holder : enchantments.keySet()) {
            if (holder.is(Enchantments.FEATHER_FALLING) && enchantments.getLevel(holder) > 0) {
                return true;
            }
        }
        return false;
    }

    private static RelativeVec3 directionToRelativeVec(String direction) {
        if (direction == null || direction.isBlank()) {
            return new RelativeVec3(0, 0, 0);
        }
        int up = 0;
        String base = direction;
        if (base.endsWith("-above")) {
            up = 1;
            base = base.substring(0, base.length() - "-above".length());
        } else if (base.endsWith("-below")) {
            up = -1;
            base = base.substring(0, base.length() - "-below".length());
        }
        return switch (base) {
            case "front" -> new RelativeVec3(1, 0, up);
            case "front-right" -> new RelativeVec3(1, 1, up);
            case "right" -> new RelativeVec3(0, 1, up);
            case "back-right" -> new RelativeVec3(-1, 1, up);
            case "back" -> new RelativeVec3(-1, 0, up);
            case "back-left" -> new RelativeVec3(-1, -1, up);
            case "left" -> new RelativeVec3(0, -1, up);
            case "front-left" -> new RelativeVec3(1, -1, up);
            case "above" -> new RelativeVec3(0, 0, 1);
            case "below" -> new RelativeVec3(0, 0, -1);
            default -> new RelativeVec3(0, 0, up);
        };
    }

    private static String goalTypeName(Goal goal) {
        return switch (goal) {
            case Goal.TravelTo ignored -> "move_to";
            case Goal.FollowEntity ignored -> "follow_entity";
            case Goal.ExploreRadius ignored -> "explore_radius";
            case Goal.GatherMaterials ignored -> "gather_resource";
            case Goal.BuildBlueprint ignored -> "build_blueprint";
            case Goal.IdleGuard ignored -> "idle_guard";
        };
    }

    private static BodyStatusSnapshot toSnapshot(BodyStatusInfo info) {
        String goalSummary = info.goalSummary() != null ? info.goalSummary() : "none";
        return new BodyStatusSnapshot(
            info.state().name(),
            goalSummary,
            info.currentWaypoint(),
            info.remainingWaypoints(),
            info.stuckRetries(),
            info.activeReflex(),
            info.lastInterruptReason(),
            info.goalElapsedTicks()
        );
    }

    private static JsonObject bodyStatusJson(BodyStatusSnapshot status) {
        JsonObject obj = new JsonObject();
        obj.addProperty("state", status.state());
        obj.addProperty("goalSummary", status.goalSummary());
        if (status.currentWaypoint() != null) {
            JsonObject wp = new JsonObject();
            wp.addProperty("x", status.currentWaypoint().x());
            wp.addProperty("y", status.currentWaypoint().y());
            wp.addProperty("z", status.currentWaypoint().z());
            obj.add("currentWaypoint", wp);
        }
        obj.addProperty("remainingWaypoints", status.remainingWaypoints());
        obj.addProperty("stuckRetries", status.stuckRetries());
        if (status.activeReflex() != null) {
            obj.addProperty("activeReflex", status.activeReflex());
        }
        if (status.lastInterruptReason() != null) {
            obj.addProperty("lastInterruptReason", status.lastInterruptReason());
        }
        obj.addProperty("goalElapsedTicks", status.goalElapsedTicks());
        return obj;
    }

    private static WorldId deriveWorldId(Minecraft mc) {
        IntegratedServer integrated = mc.getSingleplayerServer();
        if (integrated != null) {
            Path root = integrated.getWorldPath(LevelResource.ROOT);
            String raw = null;
            if (root != null) {
                Path fileName = root.normalize().getFileName();
                if (fileName != null) {
                    raw = fileName.toString();
                }
            }
            if (raw == null || raw.isBlank()) {
                raw = integrated.getWorldData().getLevelName();
            }
            return new WorldId("sp:" + sanitizeSegment(raw));
        }
        ServerData serverData = mc.getCurrentServer();
        if (serverData != null && serverData.ip != null && !serverData.ip.isBlank()) {
            return new WorldId("mp:" + normalizeAddress(serverData.ip));
        }
        return new WorldId("local:unknown");
    }

    private static String sanitizeSegment(String value) {
        if (value == null || value.isBlank()) {
            return "world";
        }
        String cleaned = value.trim().toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9._-]+", "_")
            .replaceAll("_+", "_")
            .replaceAll("^_+|_+$", "");
        return cleaned.isEmpty() ? "world" : cleaned;
    }

    private static String normalizeAddress(String ip) {
        String trimmed = ip.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return "unknown";
        }
        if (trimmed.startsWith("[")) {
            int close = trimmed.indexOf(']');
            if (close > 0 && close + 1 < trimmed.length() && trimmed.charAt(close + 1) == ':') {
                return trimmed;
            }
            return trimmed + ":25565";
        }
        int colon = trimmed.indexOf(':');
        if (colon >= 0) {
            return trimmed;
        }
        return trimmed + ":25565";
    }
}
