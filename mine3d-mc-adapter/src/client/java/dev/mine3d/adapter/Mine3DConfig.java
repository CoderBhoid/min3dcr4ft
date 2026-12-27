package dev.mine3d.adapter;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.mine3d.body.AimConfig;
import dev.mine3d.body.BridgeMode;
import dev.mine3d.bridge.mcp.McpServerConfig;
import dev.mine3d.bridge.runtime.ChatSafetyGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class Mine3DConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger(Mine3DMod.MOD_ID + "-config");
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public static final String FILE_NAME = "mine3d.json";
    private static final String DEFAULT_BRIDGE_STYLE = "ninja";
    private static final int DEFAULT_BRIDGE_HUMAN_JITTER_TICKS = 1;
    private static final int MAX_BRIDGE_HUMAN_JITTER_TICKS = 5;
    private static final List<String> DEFAULT_BRIDGE_BLOCK_WHITELIST = List.of(
        "minecraft:cobblestone",
        "minecraft:cobbled_deepslate",
        "minecraft:dirt",
        "minecraft:stone",
        "minecraft:netherrack",
        "minecraft:oak_planks",
        "minecraft:spruce_planks",
        "minecraft:birch_planks",
        "minecraft:andesite",
        "minecraft:diorite",
        "minecraft:granite"
    );

    private final String host;
    private final int port;
    private final int maxRequestsPerSecond;
    private final int maxChatLength;
    private final long minChatIntervalMs;
    private final int maxLidarRays;
    private final double maxLidarDistance;
    private final long scanBudgetNanos;
    private final int maxSectionsPerTick;
    private final boolean autoDisablePauseOnLostFocus;
    private final boolean allowNonLoopback;
    private final long commandTimeoutMs;
    private final long sessionIdleSeconds;
    private final List<String> allowedChatCommands;
    private final boolean naturalLookEnabled;
    private final double aimToleranceDegrees;
    private final int settleTicksBeforeAct;
    private final int postActHoldTicks;
    private final boolean parkourEnabled;
    private final boolean bridgingEnabled;
    private final String bridgeStyle;
    private final int bridgeHumanJitterTicks;
    private final List<String> bridgeBlockWhitelist;

    public Mine3DConfig(
        String host,
        int port,
        int maxRequestsPerSecond,
        int maxChatLength,
        long minChatIntervalMs,
        int maxLidarRays,
        double maxLidarDistance,
        long scanBudgetNanos,
        int maxSectionsPerTick,
        boolean autoDisablePauseOnLostFocus,
        boolean allowNonLoopback,
        long commandTimeoutMs,
        long sessionIdleSeconds,
        List<String> allowedChatCommands,
        boolean naturalLookEnabled,
        double aimToleranceDegrees,
        int settleTicksBeforeAct,
        int postActHoldTicks
    ) {
        this(
            host,
            port,
            maxRequestsPerSecond,
            maxChatLength,
            minChatIntervalMs,
            maxLidarRays,
            maxLidarDistance,
            scanBudgetNanos,
            maxSectionsPerTick,
            autoDisablePauseOnLostFocus,
            allowNonLoopback,
            commandTimeoutMs,
            sessionIdleSeconds,
            allowedChatCommands,
            naturalLookEnabled,
            aimToleranceDegrees,
            settleTicksBeforeAct,
            postActHoldTicks,
            true,
            true,
            DEFAULT_BRIDGE_STYLE,
            DEFAULT_BRIDGE_HUMAN_JITTER_TICKS,
            DEFAULT_BRIDGE_BLOCK_WHITELIST
        );
    }

    public Mine3DConfig(
        String host,
        int port,
        int maxRequestsPerSecond,
        int maxChatLength,
        long minChatIntervalMs,
        int maxLidarRays,
        double maxLidarDistance,
        long scanBudgetNanos,
        int maxSectionsPerTick,
        boolean autoDisablePauseOnLostFocus,
        boolean allowNonLoopback,
        long commandTimeoutMs,
        long sessionIdleSeconds,
        List<String> allowedChatCommands,
        boolean naturalLookEnabled,
        double aimToleranceDegrees,
        int settleTicksBeforeAct,
        int postActHoldTicks,
        boolean parkourEnabled,
        boolean bridgingEnabled,
        String bridgeStyle,
        int bridgeHumanJitterTicks,
        List<String> bridgeBlockWhitelist
    ) {
        this.host = Objects.requireNonNull(host, "host");
        this.port = port;
        this.maxRequestsPerSecond = maxRequestsPerSecond;
        this.maxChatLength = maxChatLength;
        this.minChatIntervalMs = minChatIntervalMs;
        this.maxLidarRays = maxLidarRays;
        this.maxLidarDistance = maxLidarDistance;
        this.scanBudgetNanos = scanBudgetNanos;
        this.maxSectionsPerTick = maxSectionsPerTick;
        this.autoDisablePauseOnLostFocus = autoDisablePauseOnLostFocus;
        this.allowNonLoopback = allowNonLoopback;
        this.commandTimeoutMs = commandTimeoutMs;
        this.sessionIdleSeconds = sessionIdleSeconds;
        Objects.requireNonNull(allowedChatCommands, "allowedChatCommands");
        Set<String> normalized = new LinkedHashSet<>();
        for (String command : allowedChatCommands) {
            if (command != null && !command.isBlank()) {
                normalized.add(ChatSafetyGuard.normalizeCommand(command));
            }
        }
        List<String> sorted = new ArrayList<>(normalized);
        Collections.sort(sorted);
        this.allowedChatCommands = List.copyOf(sorted);
        this.naturalLookEnabled = naturalLookEnabled;
        this.aimToleranceDegrees = aimToleranceDegrees;
        this.settleTicksBeforeAct = settleTicksBeforeAct;
        this.postActHoldTicks = postActHoldTicks;
        this.parkourEnabled = parkourEnabled;
        this.bridgingEnabled = bridgingEnabled;
        this.bridgeStyle = Objects.requireNonNull(bridgeStyle, "bridgeStyle").trim().toLowerCase(Locale.ROOT);
        this.bridgeHumanJitterTicks = bridgeHumanJitterTicks;
        Objects.requireNonNull(bridgeBlockWhitelist, "bridgeBlockWhitelist");
        Set<String> normalizedWhitelist = new LinkedHashSet<>();
        for (String blockId : bridgeBlockWhitelist) {
            if (blockId != null && !blockId.isBlank()) {
                normalizedWhitelist.add(blockId.trim());
            }
        }
        this.bridgeBlockWhitelist = List.copyOf(normalizedWhitelist);
    }

    public static Mine3DConfig defaults() {
        return new Mine3DConfig(
            "127.0.0.1",
            8080,
            30,
            120,
            1500L,
            128,
            64.0,
            1_500_000L,
            3,
            true,
            false,
            2000L,
            300L,
            List.of(),
            true,
            4.5,
            1,
            3,
            true,
            true,
            DEFAULT_BRIDGE_STYLE,
            DEFAULT_BRIDGE_HUMAN_JITTER_TICKS,
            DEFAULT_BRIDGE_BLOCK_WHITELIST
        );
    }

    public static Mine3DConfig loadOrCreate(Path configDir) {
        Objects.requireNonNull(configDir, "configDir");
        Path file = configDir.resolve(FILE_NAME);
        Mine3DConfig defaults = defaults();
        if (!Files.exists(file)) {
            defaults.save(file);
            return defaults;
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                LOGGER.warn("Invalid {} (expected JSON object); using defaults", file);
                return defaults;
            }
            JsonObject obj = parsed.getAsJsonObject();
            Mine3DConfig loaded = new Mine3DConfig(
                readString(obj, "host", defaults.host),
                readInt(obj, "port", defaults.port),
                readInt(obj, "maxRequestsPerSecond", defaults.maxRequestsPerSecond),
                readInt(obj, "maxChatLength", defaults.maxChatLength),
                readLong(obj, "minChatIntervalMs", defaults.minChatIntervalMs),
                readInt(obj, "maxLidarRays", defaults.maxLidarRays),
                readDouble(obj, "maxLidarDistance", defaults.maxLidarDistance),
                readLong(obj, "scanBudgetNanos", defaults.scanBudgetNanos),
                readInt(obj, "maxSectionsPerTick", defaults.maxSectionsPerTick),
                readBoolean(obj, "autoDisablePauseOnLostFocus", defaults.autoDisablePauseOnLostFocus),
                readBoolean(obj, "allowNonLoopback", defaults.allowNonLoopback),
                readLong(obj, "commandTimeoutMs", defaults.commandTimeoutMs),
                readLong(obj, "sessionIdleSeconds", defaults.sessionIdleSeconds),
                readStringList(obj, "allowedChatCommands"),
                readBoolean(obj, "naturalLookEnabled", defaults.naturalLookEnabled),
                readDouble(obj, "aimToleranceDegrees", defaults.aimToleranceDegrees),
                readInt(obj, "settleTicksBeforeAct", defaults.settleTicksBeforeAct),
                readInt(obj, "postActHoldTicks", defaults.postActHoldTicks),
                readBoolean(obj, "parkourEnabled", defaults.parkourEnabled),
                readBoolean(obj, "bridgingEnabled", defaults.bridgingEnabled),
                readString(obj, "bridgeStyle", defaults.bridgeStyle),
                readInt(obj, "bridgeHumanJitterTicks", defaults.bridgeHumanJitterTicks),
                readStringListOrDefault(obj, "bridgeBlockWhitelist", defaults.bridgeBlockWhitelist)
            );
            if (loaded.maxChatLength < 1 || loaded.maxChatLength > 256 || loaded.minChatIntervalMs < 0L) {
                LOGGER.warn("Invalid chat limits in {}; using defaults", file);
                return defaults;
            }
            loaded.toMcpServerConfig();
            if (loaded.scanBudgetNanos <= 0L || loaded.maxSectionsPerTick <= 0) {
                LOGGER.warn("Invalid scan limits in {}; using defaults", file);
                return defaults;
            }
            if (!Double.isFinite(loaded.aimToleranceDegrees)
                || loaded.aimToleranceDegrees <= 0.0
                || loaded.settleTicksBeforeAct < 0
                || loaded.postActHoldTicks < 0) {
                LOGGER.warn("Invalid aim settings in {}; using defaults", file);
                return defaults;
            }
            if (!"ninja".equals(loaded.bridgeStyle) && !"safe".equals(loaded.bridgeStyle)) {
                LOGGER.warn("Invalid bridgeStyle '{}' in {}; using defaults", loaded.bridgeStyle, file);
                return defaults;
            }
            if (loaded.bridgeHumanJitterTicks < 0 || loaded.bridgeHumanJitterTicks > MAX_BRIDGE_HUMAN_JITTER_TICKS) {
                LOGGER.warn("Invalid bridgeHumanJitterTicks {} in {}; using defaults", loaded.bridgeHumanJitterTicks, file);
                return defaults;
            }
            loaded.toAimConfig();
            return loaded;
        } catch (IOException | JsonParseException | IllegalArgumentException e) {
            LOGGER.warn("Failed to load {}: {}; using defaults", file, e.getMessage());
            return defaults;
        }
    }

    public void save(Path file) {
        Objects.requireNonNull(file, "file");
        JsonObject obj = new JsonObject();
        obj.addProperty("host", host);
        obj.addProperty("port", port);
        obj.addProperty("maxRequestsPerSecond", maxRequestsPerSecond);
        obj.addProperty("maxChatLength", maxChatLength);
        obj.addProperty("minChatIntervalMs", minChatIntervalMs);
        obj.addProperty("maxLidarRays", maxLidarRays);
        obj.addProperty("maxLidarDistance", maxLidarDistance);
        obj.addProperty("scanBudgetNanos", scanBudgetNanos);
        obj.addProperty("maxSectionsPerTick", maxSectionsPerTick);
        obj.addProperty("autoDisablePauseOnLostFocus", autoDisablePauseOnLostFocus);
        obj.addProperty("allowNonLoopback", allowNonLoopback);
        obj.addProperty("commandTimeoutMs", commandTimeoutMs);
        obj.addProperty("sessionIdleSeconds", sessionIdleSeconds);
        JsonArray commands = new JsonArray();
        for (String command : allowedChatCommands) {
            commands.add(command);
        }
        obj.add("allowedChatCommands", commands);
        obj.addProperty("naturalLookEnabled", naturalLookEnabled);
        obj.addProperty("aimToleranceDegrees", aimToleranceDegrees);
        obj.addProperty("settleTicksBeforeAct", settleTicksBeforeAct);
        obj.addProperty("postActHoldTicks", postActHoldTicks);
        obj.addProperty("parkourEnabled", parkourEnabled);
        obj.addProperty("bridgingEnabled", bridgingEnabled);
        obj.addProperty("bridgeStyle", bridgeStyle);
        obj.addProperty("bridgeHumanJitterTicks", bridgeHumanJitterTicks);
        JsonArray bridgeBlocks = new JsonArray();
        for (String blockId : bridgeBlockWhitelist) {
            bridgeBlocks.add(blockId);
        }
        obj.add("bridgeBlockWhitelist", bridgeBlocks);
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, PRETTY_GSON.toJson(obj) + System.lineSeparator(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("Failed to write {}: {}", file, e.getMessage());
        }
    }

    public McpServerConfig toMcpServerConfig() {
        return new McpServerConfig(
            host,
            port,
            maxRequestsPerSecond,
            maxChatLength,
            maxLidarRays,
            maxLidarDistance,
            autoDisablePauseOnLostFocus,
            allowNonLoopback,
            commandTimeoutMs,
            sessionIdleSeconds,
            Set.copyOf(allowedChatCommands),
            minChatIntervalMs
        );
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public int maxRequestsPerSecond() {
        return maxRequestsPerSecond;
    }

    public int maxChatLength() {
        return maxChatLength;
    }

    public long minChatIntervalMs() {
        return minChatIntervalMs;
    }

    public int maxLidarRays() {
        return maxLidarRays;
    }

    public double maxLidarDistance() {
        return maxLidarDistance;
    }

    public long scanBudgetNanos() {
        return scanBudgetNanos;
    }

    public int maxSectionsPerTick() {
        return maxSectionsPerTick;
    }

    public boolean autoDisablePauseOnLostFocus() {
        return autoDisablePauseOnLostFocus;
    }

    public boolean allowNonLoopback() {
        return allowNonLoopback;
    }

    public long commandTimeoutMs() {
        return commandTimeoutMs;
    }

    public long sessionIdleSeconds() {
        return sessionIdleSeconds;
    }

    public List<String> allowedChatCommands() {
        return allowedChatCommands;
    }

    public boolean naturalLookEnabled() {
        return naturalLookEnabled;
    }

    public double aimToleranceDegrees() {
        return aimToleranceDegrees;
    }

    public int settleTicksBeforeAct() {
        return settleTicksBeforeAct;
    }

    public int postActHoldTicks() {
        return postActHoldTicks;
    }

    public boolean parkourEnabled() {
        return parkourEnabled;
    }

    public boolean bridgingEnabled() {
        return bridgingEnabled;
    }

    public String bridgeStyle() {
        return bridgeStyle;
    }

    public int bridgeHumanJitterTicks() {
        return bridgeHumanJitterTicks;
    }

    public List<String> bridgeBlockWhitelist() {
        return bridgeBlockWhitelist;
    }

    public BridgeMode toBridgeMode() {
        return "safe".equalsIgnoreCase(bridgeStyle) ? BridgeMode.SAFE_SNEAK : BridgeMode.NINJA;
    }

    public AimConfig toAimConfig() {
        return new AimConfig(
            naturalLookEnabled,
            (float) aimToleranceDegrees,
            settleTicksBeforeAct,
            postActHoldTicks,
            20.0f
        );
    }

    private static String readString(JsonObject obj, String key, String fallback) {
        if (!hasNonNull(obj, key) || !obj.get(key).isJsonPrimitive()) {
            return fallback;
        }
        return obj.get(key).getAsString();
    }

    private static int readInt(JsonObject obj, String key, int fallback) {
        if (!hasNonNull(obj, key) || !obj.get(key).isJsonPrimitive()) {
            return fallback;
        }
        return obj.get(key).getAsInt();
    }

    private static long readLong(JsonObject obj, String key, long fallback) {
        if (!hasNonNull(obj, key) || !obj.get(key).isJsonPrimitive()) {
            return fallback;
        }
        return obj.get(key).getAsLong();
    }

    private static double readDouble(JsonObject obj, String key, double fallback) {
        if (!hasNonNull(obj, key) || !obj.get(key).isJsonPrimitive()) {
            return fallback;
        }
        return obj.get(key).getAsDouble();
    }

    private static boolean readBoolean(JsonObject obj, String key, boolean fallback) {
        if (!hasNonNull(obj, key) || !obj.get(key).isJsonPrimitive()) {
            return fallback;
        }
        return obj.get(key).getAsBoolean();
    }

    private static List<String> readStringList(JsonObject obj, String key) {
        return readStringListOrDefault(obj, key, List.of());
    }

    private static List<String> readStringListOrDefault(JsonObject obj, String key, List<String> fallback) {
        if (!hasNonNull(obj, key) || !obj.get(key).isJsonArray()) {
            return fallback;
        }
        List<String> values = new ArrayList<>();
        for (JsonElement element : obj.getAsJsonArray(key)) {
            if (element != null && element.isJsonPrimitive()) {
                values.add(element.getAsString());
            }
        }
        return values;
    }

    private static boolean hasNonNull(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull();
    }
}
