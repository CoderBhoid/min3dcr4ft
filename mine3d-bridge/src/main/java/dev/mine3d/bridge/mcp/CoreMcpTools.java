package dev.mine3d.bridge.mcp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.mine3d.bridge.runtime.ChatSafetyGuard;
import dev.mine3d.bridge.runtime.LidarRaySpec;
import dev.mine3d.bridge.runtime.LidarRequest;
import dev.mine3d.bridge.runtime.LidarResult;
import dev.mine3d.bridge.runtime.Mine3DWorldBridge;
import dev.mine3d.bridge.runtime.PlayerStatusSnapshot;
import dev.mine3d.bridge.spi.AddonRegistry;
import dev.mine3d.bridge.spi.Mine3DActionAddon;
import dev.mine3d.bridge.spi.Mine3DSensorAddon;
import dev.mine3d.bridge.spi.ToolDescriptor;
import dev.mine3d.bridge.spi.ToolResult;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.FeatureTag;
import dev.mine3d.spatial.Landmark;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SpatialMemoryStore;
import dev.mine3d.spatial.WorldEvent;
import dev.mine3d.spatial.json.SpatialJson;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class CoreMcpTools {
    private static final int DEFAULT_QUERY_RADIUS = 24;
    private static final int MAX_QUERY_RADIUS = 128;
    private static final int DEFAULT_EVENT_LIMIT = 30;
    private static final int MAX_EVENT_LIMIT = 100;
    private static final int DEFAULT_LIDAR_COUNT = 8;
    private static final double DEFAULT_LIDAR_DIST = 32.0;

    private static final String SCHEMA_EMPTY = """
        {"type":"object","properties":{},"additionalProperties":false}
        """;
    private static final String SCHEMA_QUERY_SPATIAL_MAP = """
        {"type":"object","properties":{"center":{"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["x","y","z"]},"landmark":{"type":"string"},"radius":{"type":"integer","minimum":0,"maximum":128},"filter":{"type":"string"}}}
        """;
    private static final String SCHEMA_POLL_EVENTS = """
        {"type":"object","properties":{"drain":{"type":"boolean"},"limit":{"type":"integer","minimum":1,"maximum":100}}}
        """;
    private static final String SCHEMA_LIDAR_SCAN = """
        {"type":"object","properties":{"angles":{"type":"array","items":{"type":"object","properties":{"yaw":{"type":"number"},"pitch":{"type":"number"}},"required":["yaw","pitch"]}},"horizontalCount":{"type":"integer","minimum":1},"pitch":{"type":"number"},"max_dist":{"type":"number","exclusiveMinimum":0}}}
        """;
    private static final String SCHEMA_FIND_FLAT_SITE = """
        {"type":"object","properties":{"width":{"type":"integer","minimum":1},"depth":{"type":"integer","minimum":1},"max_slope":{"type":"integer","minimum":0}},"required":["width","depth"]}
        """;
    private static final String SCHEMA_TAG_LANDMARK = """
        {"type":"object","properties":{"name":{"type":"string"},"pos":{"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["x","y","z"]},"notes":{"type":"string"}},"required":["name"]}
        """;
    private static final String SCHEMA_SEND_CHAT = """
        {"type":"object","properties":{"message":{"type":"string"}},"required":["message"]}
        """;

    private CoreMcpTools() {
    }

    public static void register(AddonRegistry registry, Mine3DWorldBridge bridge, McpServerConfig config) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(bridge, "bridge");
        Objects.requireNonNull(config, "config");

        Gson spatialGson = SpatialJson.createGson();
        ChatSafetyGuard chatGuard = new ChatSafetyGuard(config.maxChatLength(), config.allowedChatCommands());

        List<ToolDescriptor> sensorTools = List.of(
            new ToolDescriptor("get_ego_view", "Returns the current egocentric spatial view around the player.", SCHEMA_EMPTY.trim()),
            new ToolDescriptor("query_spatial_map", "Queries stored spatial cells around a center coordinate or landmark.", SCHEMA_QUERY_SPATIAL_MAP.trim()),
            new ToolDescriptor("poll_ephemeral_events", "Snapshots or drains recent ephemeral world events.", SCHEMA_POLL_EVENTS.trim()),
            new ToolDescriptor("lidar_scan", "Casts bounded relative ray probes from the player viewpoint.", SCHEMA_LIDAR_SCAN.trim()),
            new ToolDescriptor("find_flat_site", "Finds a flat buildable site in the current dimension.", SCHEMA_FIND_FLAT_SITE.trim()),
            new ToolDescriptor("tag_landmark", "Creates or updates a named landmark in spatial memory.", SCHEMA_TAG_LANDMARK.trim()),
            new ToolDescriptor("get_inventory_and_status", "Returns current player vitals, pose, and inventory.", SCHEMA_EMPTY.trim())
        );

        registry.registerSensor(new Mine3DSensorAddon() {
            @Override
            public String id() {
                return "mine3d-core-sensors";
            }

            @Override
            public List<ToolDescriptor> tools() {
                return sensorTools;
            }

            @Override
            public ToolResult invoke(String toolName, String argsJson) {
                try {
                    JsonObject args = parseArgsObject(argsJson);
                    return switch (toolName) {
                        case "get_ego_view" -> handleGetEgoView(bridge);
                        case "query_spatial_map" -> handleQuerySpatialMap(bridge, spatialGson, args);
                        case "poll_ephemeral_events" -> handlePollEvents(bridge, spatialGson, args);
                        case "lidar_scan" -> handleLidarScan(bridge, config, args);
                        case "find_flat_site" -> handleFindFlatSite(bridge, args);
                        case "tag_landmark" -> handleTagLandmark(bridge, spatialGson, args);
                        case "get_inventory_and_status" -> handleGetStatus(bridge);
                        default -> ToolResult.failure("Unknown sensor tool: " + toolName, "UNKNOWN_TOOL");
                    };
                } catch (IllegalArgumentException | JsonParseException e) {
                    return ToolResult.failure(e.getMessage(), "INVALID_ARGS");
                }
            }
        });

        List<ToolDescriptor> actionTools = List.of(
            new ToolDescriptor("send_chat", "Sends a safety-validated chat message.", SCHEMA_SEND_CHAT.trim())
        );

        registry.registerAction(new Mine3DActionAddon() {
            @Override
            public String id() {
                return "mine3d-core-actions";
            }

            @Override
            public List<ToolDescriptor> tools() {
                return actionTools;
            }

            @Override
            public ToolResult invoke(String toolName, String argsJson) {
                if (!"send_chat".equals(toolName)) {
                    return ToolResult.failure("Unknown action tool: " + toolName, "UNKNOWN_TOOL");
                }
                try {
                    JsonObject args = parseArgsObject(argsJson);
                    return handleSendChat(bridge, config, chatGuard, args);
                } catch (IllegalArgumentException | JsonParseException e) {
                    return ToolResult.failure(e.getMessage(), "INVALID_ARGS");
                }
            }
        });
    }

    private static ToolResult handleGetEgoView(Mine3DWorldBridge bridge) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        Optional<EgoView> view = bridge.currentEgoView();
        if (view.isEmpty()) {
            return worldNotReady();
        }
        return ToolResult.success("Ego view captured", BridgeJson.egoView(view.get()).toString());
    }

    private static ToolResult handleQuerySpatialMap(Mine3DWorldBridge bridge, Gson spatialGson, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        Optional<DimensionId> dimOpt = currentDimension(bridge);
        Optional<BlockPos3i> playerPosOpt = currentPosition(bridge);
        if (dimOpt.isEmpty() || playerPosOpt.isEmpty()) {
            return worldNotReady();
        }
        DimensionId dimension = dimOpt.get();
        SpatialMemoryStore store = bridge.spatialStore();

        BlockPos3i center;
        if (hasObject(args, "center")) {
            center = parsePos(args.getAsJsonObject("center"));
        } else if (hasNonNull(args, "landmark")) {
            String name = args.get("landmark").getAsString();
            Optional<Landmark> landmark = store.getLandmark(name);
            if (landmark.isEmpty()) {
                return ToolResult.failure("Landmark not found: " + name, "NOT_FOUND");
            }
            center = landmark.get().pos();
        } else {
            center = playerPosOpt.get();
        }

        int radius = hasNonNull(args, "radius") ? args.get("radius").getAsInt() : DEFAULT_QUERY_RADIUS;
        if (radius < 0) {
            throw new IllegalArgumentException("radius must be >= 0");
        }
        radius = Math.min(radius, MAX_QUERY_RADIUS);

        FeatureTag filter = null;
        if (hasNonNull(args, "filter")) {
            String rawFilter = args.get("filter").getAsString();
            if (!rawFilter.isBlank()) {
                filter = new FeatureTag(rawFilter);
            }
        }

        List<SpatialCell> matches = store.queryArea(dimension, center, radius, filter);
        JsonObject payload = new JsonObject();
        payload.addProperty("dimension", dimension.value());
        payload.add("center", BridgeJson.pos(center));
        payload.addProperty("radius", radius);
        if (filter != null) {
            payload.addProperty("filter", filter.value());
        }
        payload.addProperty("count", matches.size());
        JsonArray cells = new JsonArray();
        for (SpatialCell cell : matches) {
            cells.add(spatialGson.toJsonTree(cell, SpatialCell.class));
        }
        payload.add("cells", cells);
        return ToolResult.success("Found " + matches.size() + " spatial cells", payload.toString());
    }

    private static ToolResult handlePollEvents(Mine3DWorldBridge bridge, Gson spatialGson, JsonObject args) {
        boolean drain = hasNonNull(args, "drain") && args.get("drain").getAsBoolean();
        int limit = hasNonNull(args, "limit") ? args.get("limit").getAsInt() : DEFAULT_EVENT_LIMIT;
        limit = Math.max(1, Math.min(limit, MAX_EVENT_LIMIT));

        List<WorldEvent> raw = drain ? bridge.eventBuffer().drain() : bridge.eventBuffer().snapshot();
        int fromIndex = Math.max(0, raw.size() - limit);
        List<WorldEvent> slice = raw.subList(fromIndex, raw.size());

        JsonObject payload = new JsonObject();
        payload.addProperty("drained", drain);
        payload.addProperty("count", slice.size());
        JsonArray events = new JsonArray();
        for (WorldEvent event : slice) {
            events.add(spatialGson.toJsonTree(event, WorldEvent.class));
        }
        payload.add("events", events);
        return ToolResult.success("Returned " + slice.size() + " events", payload.toString());
    }

    private static ToolResult handleLidarScan(Mine3DWorldBridge bridge, McpServerConfig config, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        double maxDist = hasNonNull(args, "max_dist") ? args.get("max_dist").getAsDouble() : DEFAULT_LIDAR_DIST;
        if (!Double.isFinite(maxDist) || maxDist <= 0.0) {
            throw new IllegalArgumentException("max_dist must be finite and > 0");
        }
        maxDist = Math.min(maxDist, config.maxLidarDistance());

        List<LidarRaySpec> rays = new ArrayList<>();
        if (hasNonNull(args, "angles")) {
            JsonArray arr = args.getAsJsonArray("angles");
            for (JsonElement el : arr) {
                JsonObject spec = el.getAsJsonObject();
                rays.add(new LidarRaySpec(spec.get("yaw").getAsDouble(), spec.get("pitch").getAsDouble()));
            }
        } else {
            int count = hasNonNull(args, "horizontalCount") ? args.get("horizontalCount").getAsInt() : DEFAULT_LIDAR_COUNT;
            if (count <= 0) {
                throw new IllegalArgumentException("horizontalCount must be > 0");
            }
            if (count > config.maxLidarRays()) {
                return ToolResult.failure("horizontalCount exceeds maxLidarRays " + config.maxLidarRays(), "INVALID_ARGS");
            }
            double pitch = hasNonNull(args, "pitch") ? args.get("pitch").getAsDouble() : 0.0;
            double step = 360.0 / count;
            for (int i = 0; i < count; i++) {
                rays.add(new LidarRaySpec(-180.0 + i * step, pitch));
            }
        }

        LidarRequest request = new LidarRequest(rays, maxDist);
        request.validateWithin(config.maxLidarRays(), config.maxLidarDistance());

        try {
            LidarResult result = bridge.lidarScan(request).get(config.commandTimeoutMs(), TimeUnit.MILLISECONDS);
            return ToolResult.success("Lidar scan completed", BridgeJson.lidarResult(result).toString());
        } catch (TimeoutException e) {
            return ToolResult.failure("Lidar scan timed out", "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.failure("Lidar scan interrupted", "INTERRUPTED");
        } catch (ExecutionException e) {
            return ToolResult.failure("Lidar scan failed: " + e.getCause().getMessage(), "LIDAR_FAILED");
        }
    }

    private static ToolResult handleFindFlatSite(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        Optional<DimensionId> dimOpt = currentDimension(bridge);
        if (dimOpt.isEmpty()) {
            return worldNotReady();
        }
        int width = requireInt(args, "width");
        int depth = requireInt(args, "depth");
        int maxSlope = hasNonNull(args, "max_slope") ? args.get("max_slope").getAsInt() : 1;

        Optional<BlockPos3i> site = bridge.spatialStore().findFlatSite(dimOpt.get(), width, depth, maxSlope);
        JsonObject payload = new JsonObject();
        payload.addProperty("found", site.isPresent());
        site.ifPresent(pos -> payload.add("pos", BridgeJson.pos(pos)));
        return ToolResult.success(site.isPresent() ? "Flat site found" : "No flat site found", payload.toString());
    }

    private static ToolResult handleTagLandmark(Mine3DWorldBridge bridge, Gson spatialGson, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        Optional<DimensionId> dimOpt = currentDimension(bridge);
        Optional<BlockPos3i> playerPosOpt = currentPosition(bridge);
        if (dimOpt.isEmpty() || playerPosOpt.isEmpty()) {
            return worldNotReady();
        }
        if (!hasNonNull(args, "name")) {
            throw new IllegalArgumentException("name is required");
        }
        String name = args.get("name").getAsString();
        BlockPos3i pos = hasObject(args, "pos") ? parsePos(args.getAsJsonObject("pos")) : playerPosOpt.get();
        String notes = hasNonNull(args, "notes") ? args.get("notes").getAsString() : "";

        Landmark landmark = new Landmark(name, dimOpt.get(), pos, notes);
        bridge.spatialStore().tagLandmark(landmark);
        return ToolResult.success("Landmark tagged: " + name, spatialGson.toJson(landmark, Landmark.class));
    }

    private static ToolResult handleGetStatus(Mine3DWorldBridge bridge) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        Optional<PlayerStatusSnapshot> status = bridge.currentStatus();
        if (status.isEmpty()) {
            return worldNotReady();
        }
        return ToolResult.success("Status captured", BridgeJson.status(status.get()).toString());
    }

    private static ToolResult handleSendChat(
        Mine3DWorldBridge bridge,
        McpServerConfig config,
        ChatSafetyGuard guard,
        JsonObject args
    ) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        String raw = hasNonNull(args, "message") ? args.get("message").getAsString() : null;
        ChatSafetyGuard.ValidationResult validation = guard.validate(raw);
        if (!validation.allowed()) {
            return ToolResult.failure(validation.reason(), "CHAT_BLOCKED");
        }
        try {
            bridge.sendChat(validation.sanitized()).get(config.commandTimeoutMs(), TimeUnit.MILLISECONDS);
            JsonObject payload = new JsonObject();
            payload.addProperty("sent", true);
            payload.addProperty("message", validation.sanitized());
            return ToolResult.success("Chat message sent", payload.toString());
        } catch (TimeoutException e) {
            return ToolResult.failure("Chat send timed out", "TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.failure("Chat send interrupted", "INTERRUPTED");
        } catch (ExecutionException e) {
            return ToolResult.failure("Chat send failed: " + e.getCause().getMessage(), "CHAT_FAILED");
        }
    }

    private static Optional<DimensionId> currentDimension(Mine3DWorldBridge bridge) {
        return bridge.currentStatus().map(PlayerStatusSnapshot::dimension)
            .or(() -> bridge.currentEgoView().map(EgoView::dimension));
    }

    private static Optional<BlockPos3i> currentPosition(Mine3DWorldBridge bridge) {
        return bridge.currentStatus().map(PlayerStatusSnapshot::position)
            .or(() -> bridge.currentEgoView().map(EgoView::agentPos));
    }

    private static JsonObject parseArgsObject(String argsJson) {
        if (argsJson == null || argsJson.isBlank()) {
            return new JsonObject();
        }
        JsonElement parsed = JsonParser.parseString(argsJson);
        if (!parsed.isJsonObject()) {
            throw new IllegalArgumentException("Tool arguments must be a JSON object");
        }
        return parsed.getAsJsonObject();
    }

    private static BlockPos3i parsePos(JsonObject obj) {
        return new BlockPos3i(requireInt(obj, "x"), requireInt(obj, "y"), requireInt(obj, "z"));
    }

    private static int requireInt(JsonObject obj, String key) {
        if (!hasNonNull(obj, key)) {
            throw new IllegalArgumentException(key + " is required");
        }
        return obj.get(key).getAsInt();
    }

    private static boolean hasNonNull(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull();
    }

    private static boolean hasObject(JsonObject obj, String key) {
        return hasNonNull(obj, key) && obj.get(key).isJsonObject();
    }

    private static ToolResult worldNotReady() {
        return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
    }
}
