package dev.mine3d.adapter;

import com.mojang.authlib.GameProfile;
import dev.mine3d.bridge.mcp.CoreMcpTools;
import dev.mine3d.bridge.mcp.EmbeddedMcpServer;
import dev.mine3d.bridge.mcp.McpServerConfig;
import dev.mine3d.bridge.mcp.McpSessionListener;
import dev.mine3d.bridge.mcp.SseEventHub;
import dev.mine3d.bridge.runtime.LidarRequest;
import dev.mine3d.bridge.runtime.LidarResult;
import dev.mine3d.bridge.runtime.Mine3DWorldBridge;
import dev.mine3d.bridge.runtime.PlayerStatusSnapshot;
import dev.mine3d.bridge.runtime.SessionFocusController;
import dev.mine3d.bridge.spi.AddonRegistry;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.EphemeralEventBuffer;
import dev.mine3d.spatial.InteractableKind;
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
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.HitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class Mine3DClientRuntime implements Mine3DWorldBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger(Mine3DMod.MOD_ID + "-runtime");
    private static final int EVENT_BUFFER_CAPACITY = 64;
    private static final int SSE_QUEUE_CAPACITY = 128;
    private static final int MAX_COMMANDS_PER_TICK = 16;
    private static final int SESSION_SWEEP_INTERVAL_TICKS = 100;
    private static final long DISCONNECT_DRAIN_TIMEOUT_MS = 2_000L;

    private final SpatialMemoryStore spatialStore = new SpatialMemoryStore();
    private final EphemeralEventBuffer eventBuffer = new EphemeralEventBuffer(EVENT_BUFFER_CAPACITY);
    private final SseEventHub sseHub = new SseEventHub(SSE_QUEUE_CAPACITY);
    private final AddonRegistry addonRegistry = new AddonRegistry();
    private final ClientCommandQueue commandQueue = new ClientCommandQueue();
    private final AtomicBoolean worldReady = new AtomicBoolean(false);
    private final AtomicBoolean soundListenerRegistered = new AtomicBoolean(false);
    private final AtomicReference<WorldId> currentWorldId = new AtomicReference<>();
    private final Mine3DSoundListener soundListener = new Mine3DSoundListener(worldReady, eventBuffer, sseHub);

    private Mine3DConfig config;
    private SpatialMemoryCodec codec;
    private SessionFocusController focusController;
    private SpatialCapturePipeline capturePipeline;
    private ContainerSyncTracker containerTracker;
    private EmbeddedMcpServer mcpServer;
    private boolean started;
    private long tickCounter;

    public synchronized void start() {
        if (started) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Path configDir = FabricLoader.getInstance().getConfigDir();
        Path gameDir = FabricLoader.getInstance().getGameDir();

        config = Mine3DConfig.loadOrCreate(configDir);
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

        CoreMcpTools.register(addonRegistry, this, mcpConfig);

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
        commandQueue.setAccepting(true);
        if (soundListenerRegistered.compareAndSet(false, true)) {
            mc.getSoundManager().addListener(soundListener);
        }
        worldReady.set(true);
    }

    private void handleDisconnect(Minecraft mc) {
        worldReady.set(false);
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
    }

    private void handleChatEvent(GameProfile senderProfile, Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (!worldReady.get() || mc.level == null || message == null) {
            return;
        }
        String sender = senderProfile != null && senderProfile.name() != null && !senderProfile.name().isBlank()
            ? senderProfile.name()
            : "unknown";
        WorldEvent.ChatMessage event = new WorldEvent.ChatMessage(sender, message.getString(), mc.level.getGameTime());
        eventBuffer.push(event);
        sseHub.publish(event);
    }

    private void handleGameMessageEvent(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (!worldReady.get() || mc.level == null || message == null) {
            return;
        }
        WorldEvent.ChatMessage event = new WorldEvent.ChatMessage("game", message.getString(), mc.level.getGameTime());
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
