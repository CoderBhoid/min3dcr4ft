package dev.mine3d.bridge.mcp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.mine3d.body.Goal;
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
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.BlueprintCompiler;
import dev.mine3d.builder.CastleMacro;
import dev.mine3d.builder.CastleSpec;
import dev.mine3d.builder.GeometryOp;
import dev.mine3d.builder.MaterialManifest;
import dev.mine3d.builder.SchematicFileStore;
import dev.mine3d.builder.json.BuilderJson;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.Facing;
import dev.mine3d.spatial.FeatureTag;
import dev.mine3d.spatial.Landmark;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SpatialMemoryStore;
import dev.mine3d.spatial.WorldEvent;
import dev.mine3d.spatial.json.SpatialJson;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
    private static final int MIN_MAX_CHARS = 256;
    private static final int MAX_EGO_CHARS = 16384;
    private static final int MAX_MAP_CHARS = 24576;
    private static final double DEFAULT_ARRIVAL_RADIUS = 1.5;
    private static final double DEFAULT_FOLLOW_DISTANCE = 3.0;
    private static final int MAX_EXPLORE_RADIUS = 128;
    private static final int MAX_GATHER_COUNT = 256;
    private static final int MAX_TRANSFER_COUNT = 2304;
    private static final int MAX_CRAFT_COUNT = 256;
    private static final Set<String> EQUIP_HANDS = Set.of("main", "offhand");
    private static final Set<String> CHEST_ACTIONS = Set.of("take", "store");
    private static final int DEFAULT_CASTLE_SIZE = 21;
    private static final int MIN_CASTLE_SIZE = 9;
    private static final int MAX_CASTLE_SIZE = 65;
    private static final int DEFAULT_CASTLE_WALL_HEIGHT = 7;
    private static final int MIN_CASTLE_WALL_HEIGHT = 4;
    private static final int MAX_CASTLE_WALL_HEIGHT = 24;
    private static final int DEFAULT_CASTLE_TOWERS = 4;
    private static final int MAX_CASTLE_TOWERS = 8;
    private static final int DEFAULT_CASTLE_KEEP_FLOORS = 2;
    private static final int MIN_CASTLE_KEEP_FLOORS = 1;
    private static final int MAX_CASTLE_KEEP_FLOORS = 6;
    private static final int CASTLE_FORWARD_OFFSET = 6;
    private static final int BLUEPRINT_FORWARD_OFFSET = 4;
    private static final int CASTLE_FLAT_SITE_MAX_SLOPE = 2;
    private static final Set<String> EXPORT_FORMATS = Set.of("json", "schem_v2", "schem_v3", "litematic");
    private static final Set<String> IMPORT_FORMATS = Set.of("auto", "json", "schem_v2", "schem_v3", "litematic");

    private static final String SCHEMA_EMPTY = """
        {"type":"object","properties":{},"additionalProperties":false}
        """;
    private static final String SCHEMA_GET_EGO_VIEW = """
        {"type":"object","properties":{"detail":{"type":"string","enum":["compact","raw"]},"max_chars":{"type":"integer","minimum":256,"maximum":16384}}}
        """;
    private static final String SCHEMA_QUERY_SPATIAL_MAP = """
        {"type":"object","properties":{"center":{"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["x","y","z"]},"landmark":{"type":"string"},"radius":{"type":"integer","minimum":0,"maximum":128},"filter":{"type":"string"},"detail":{"type":"string","enum":["compact","raw"]},"max_chars":{"type":"integer","minimum":256,"maximum":24576}}}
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
    private static final String SCHEMA_MOVE_TO = """
        {"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"},"arrival_radius":{"type":"number","minimum":0}},"required":["x","y","z"]}
        """;
    private static final String SCHEMA_FOLLOW_ENTITY = """
        {"type":"object","properties":{"entity_id":{"type":"string"},"distance":{"type":"number","minimum":0}},"required":["entity_id"]}
        """;
    private static final String SCHEMA_EXPLORE_RADIUS = """
        {"type":"object","properties":{"radius":{"type":"integer","minimum":1,"maximum":128},"center":{"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["x","y","z"]}},"required":["radius"]}
        """;
    private static final String SCHEMA_GATHER_RESOURCE = """
        {"type":"object","properties":{"item_id":{"type":"string"},"count":{"type":"integer","minimum":1,"maximum":256}},"required":["item_id"]}
        """;
    private static final String SCHEMA_PLAN_BLUEPRINT = """
        {"type":"object","properties":{"name":{"type":"string"},"id":{"type":"string"},"ops":{"type":"array","items":{"type":"object","properties":{"type":{"type":"string"}},"required":["type"]}}},"required":["ops"]}
        """;
    private static final String SCHEMA_BUILD_MACRO_CASTLE = """
        {"type":"object","properties":{"style":{"type":"string"},"width":{"type":"integer","minimum":9,"maximum":65},"depth":{"type":"integer","minimum":9,"maximum":65},"wall_height":{"type":"integer","minimum":4,"maximum":24},"tower_count":{"type":"integer","minimum":0,"maximum":8},"keep_floors":{"type":"integer","minimum":1,"maximum":6},"palette":{"type":"object","additionalProperties":{"type":"string"}},"anchor":{"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["x","y","z"]},"use_flat_site":{"type":"boolean"},"execute":{"type":"boolean"},"mode":{"type":"string","enum":["creative","survival"]}}}
        """;
    private static final String SCHEMA_EXECUTE_BLUEPRINT = """
        {"type":"object","properties":{"blueprint_id":{"type":"string"},"anchor":{"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["x","y","z"]},"mode":{"type":"string","enum":["creative","survival"]}},"required":["blueprint_id"]}
        """;
    private static final String SCHEMA_EXPORT_BLUEPRINT = """
        {"type":"object","properties":{"blueprint_id":{"type":"string"},"filename":{"type":"string"},"format":{"type":"string","enum":["json","schem_v2","schem_v3","litematic"]}},"required":["blueprint_id","filename","format"]}
        """;
    private static final String SCHEMA_IMPORT_BLUEPRINT = """
        {"type":"object","properties":{"filename":{"type":"string"},"format":{"type":"string","enum":["auto","json","schem_v2","schem_v3","litematic"]}},"required":["filename"]}
        """;
    private static final String SCHEMA_EQUIP_ITEM = """
        {"type":"object","properties":{"item_id":{"type":"string"},"hand":{"type":"string","enum":["main","offhand"]}},"required":["item_id"]}
        """;
    private static final String SCHEMA_EQUIP_ARMOR = """
        {"type":"object","properties":{"auto_best":{"type":"boolean"},"item_id":{"type":"string"}}}
        """;
    private static final String SCHEMA_DROP_ITEM = """
        {"type":"object","properties":{"item_id":{"type":"string"},"count":{"type":"integer","minimum":1,"maximum":2304},"toward_player":{"type":"string"}},"required":["item_id"]}
        """;
    private static final String SCHEMA_CHEST_TRANSFER = """
        {"type":"object","properties":{"pos":{"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"}},"required":["x","y","z"]},"action":{"type":"string","enum":["take","store"]},"item_id":{"type":"string"},"count":{"type":"integer","minimum":1,"maximum":2304}},"required":["pos","action","item_id","count"]}
        """;
    private static final String SCHEMA_CRAFT_ITEM = """
        {"type":"object","properties":{"item_id":{"type":"string"},"count":{"type":"integer","minimum":1,"maximum":256},"use_nearby_table":{"type":"boolean"}},"required":["item_id"]}
        """;

    private CoreMcpTools() {
    }

    public static void register(AddonRegistry registry, Mine3DWorldBridge bridge, McpServerConfig config) {
        register(registry, bridge, config, new BlueprintStore());
    }

    public static void register(
        AddonRegistry registry,
        Mine3DWorldBridge bridge,
        McpServerConfig config,
        BlueprintStore blueprintStore
    ) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(bridge, "bridge");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(blueprintStore, "blueprintStore");

        Gson spatialGson = SpatialJson.createGson();
        Gson builderGson = BuilderJson.createGson();
        ChatSafetyGuard chatGuard = new ChatSafetyGuard(
            config.maxChatLength(),
            config.allowedChatCommands(),
            config.minChatIntervalMs()
        );

        List<ToolDescriptor> sensorTools = List.of(
            new ToolDescriptor("get_ego_view", "Returns the current egocentric spatial view around the player.", SCHEMA_GET_EGO_VIEW.trim()),
            new ToolDescriptor("query_spatial_map", "Queries stored spatial cells around a center coordinate or landmark.", SCHEMA_QUERY_SPATIAL_MAP.trim()),
            new ToolDescriptor("poll_ephemeral_events", "Snapshots or drains recent ephemeral world events.", SCHEMA_POLL_EVENTS.trim()),
            new ToolDescriptor("lidar_scan", "Casts bounded relative ray probes from the player viewpoint.", SCHEMA_LIDAR_SCAN.trim()),
            new ToolDescriptor("find_flat_site", "Finds a flat buildable site in the current dimension.", SCHEMA_FIND_FLAT_SITE.trim()),
            new ToolDescriptor("tag_landmark", "Creates or updates a named landmark in spatial memory.", SCHEMA_TAG_LANDMARK.trim()),
            new ToolDescriptor("get_inventory_and_status", "Returns current player vitals, pose, and inventory.", SCHEMA_EMPTY.trim()),
            new ToolDescriptor("get_body_status", "Returns the current autonomous body controller status.", SCHEMA_EMPTY.trim()),
            new ToolDescriptor("get_build_progress", "Returns current blueprint build progress and undo stack depth.", SCHEMA_EMPTY.trim())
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
                        case "get_ego_view" -> handleGetEgoView(bridge, args);
                        case "query_spatial_map" -> handleQuerySpatialMap(bridge, spatialGson, args);
                        case "poll_ephemeral_events" -> handlePollEvents(bridge, spatialGson, args);
                        case "lidar_scan" -> handleLidarScan(bridge, config, args);
                        case "find_flat_site" -> handleFindFlatSite(bridge, args);
                        case "tag_landmark" -> handleTagLandmark(bridge, spatialGson, args);
                        case "get_inventory_and_status" -> handleGetStatus(bridge);
                        case "get_body_status" -> handleGetBodyStatus(bridge);
                        case "get_build_progress" -> handleGetBuildProgress(bridge);
                        default -> ToolResult.failure("Unknown sensor tool: " + toolName, "UNKNOWN_TOOL");
                    };
                } catch (IllegalArgumentException | JsonParseException e) {
                    return ToolResult.failure(e.getMessage(), "INVALID_ARGS");
                }
            }
        });

        List<ToolDescriptor> actionTools = List.of(
            new ToolDescriptor("send_chat", "Sends a safety-validated chat message.", SCHEMA_SEND_CHAT.trim()),
            new ToolDescriptor("move_to", "Submits a navigation goal to move to a target position.", SCHEMA_MOVE_TO.trim()),
            new ToolDescriptor("follow_entity", "Submits a goal to follow an entity at a target distance.", SCHEMA_FOLLOW_ENTITY.trim()),
            new ToolDescriptor("explore_radius", "Submits a goal to explore within a radius around a center position.", SCHEMA_EXPLORE_RADIUS.trim()),
            new ToolDescriptor("gather_resource", "Submits a goal to gather a resource item up to a count.", SCHEMA_GATHER_RESOURCE.trim()),
            new ToolDescriptor("stop_action", "Stops the currently active autonomous body action.", SCHEMA_EMPTY.trim()),
            new ToolDescriptor("plan_blueprint", "Compiles GeometryOp DSL ops (x,y,z pos keys, BlockStateSpec objects) into a cached blueprint.", SCHEMA_PLAN_BLUEPRINT.trim()),
            new ToolDescriptor("build_macro_castle", "Generates a parametric castle blueprint and optionally executes it.", SCHEMA_BUILD_MACRO_CASTLE.trim()),
            new ToolDescriptor("execute_blueprint", "Executes a cached blueprint in creative or survival mode.", SCHEMA_EXECUTE_BLUEPRINT.trim()),
            new ToolDescriptor("resume_survival_build", "Resumes a paused survival blueprint build from saved progress.", SCHEMA_EMPTY.trim()),
            new ToolDescriptor("undo_last_creative_build", "Undoes the most recent creative blueprint build.", SCHEMA_EMPTY.trim()),
            new ToolDescriptor("export_blueprint", "Exports a cached blueprint to json, schem_v2, schem_v3, or litematic in the schematics directory.", SCHEMA_EXPORT_BLUEPRINT.trim()),
            new ToolDescriptor("import_blueprint", "Imports a blueprint from json, Sponge schematic, or Litematic format into the blueprint cache.", SCHEMA_IMPORT_BLUEPRINT.trim()),
            new ToolDescriptor("equip_item", "Equips an item from inventory into the main hand or offhand.", SCHEMA_EQUIP_ITEM.trim()),
            new ToolDescriptor("equip_armor", "Equips the best available armor automatically or a specific armor item.", SCHEMA_EQUIP_ARMOR.trim()),
            new ToolDescriptor("drop_item", "Drops a count of an item from inventory, optionally toward a player.", SCHEMA_DROP_ITEM.trim()),
            new ToolDescriptor("chest_transfer", "Takes or stores items in a chest at the target block position.", SCHEMA_CHEST_TRANSFER.trim()),
            new ToolDescriptor("craft_item", "Crafts an item using inventory ingredients and optionally a nearby crafting table.", SCHEMA_CRAFT_ITEM.trim())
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
                try {
                    JsonObject args = parseArgsObject(argsJson);
                    return switch (toolName) {
                        case "send_chat" -> handleSendChat(bridge, config, chatGuard, args);
                        case "move_to" -> handleMoveTo(bridge, args);
                        case "follow_entity" -> handleFollowEntity(bridge, args);
                        case "explore_radius" -> handleExploreRadius(bridge, args);
                        case "gather_resource" -> handleGatherResource(bridge, args);
                        case "stop_action" -> bridge.stopAction();
                        case "plan_blueprint" -> handlePlanBlueprint(builderGson, blueprintStore, args);
                        case "build_macro_castle" -> handleBuildMacroCastle(bridge, blueprintStore, args);
                        case "execute_blueprint" -> handleExecuteBlueprint(bridge, blueprintStore, args);
                        case "resume_survival_build" -> bridge.resumeSurvivalBuild();
                        case "undo_last_creative_build" -> bridge.undoLastCreativeBuild();
                        case "export_blueprint" -> handleExportBlueprint(bridge, blueprintStore, args);
                        case "import_blueprint" -> handleImportBlueprint(bridge, blueprintStore, args);
                        case "equip_item" -> handleEquipItem(bridge, args);
                        case "equip_armor" -> handleEquipArmor(bridge, args);
                        case "drop_item" -> handleDropItem(bridge, args);
                        case "chest_transfer" -> handleChestTransfer(bridge, args);
                        case "craft_item" -> handleCraftItem(bridge, args);
                        default -> ToolResult.failure("Unknown action tool: " + toolName, "UNKNOWN_TOOL");
                    };
                } catch (IllegalArgumentException | JsonParseException e) {
                    return ToolResult.failure(e.getMessage(), "INVALID_ARGS");
                }
            }
        });
    }

    private static ToolResult handleGetEgoView(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        Optional<EgoView> view = bridge.currentEgoView();
        if (view.isEmpty()) {
            return worldNotReady();
        }
        String detail = parseDetail(args);
        if ("raw".equals(detail)) {
            return ToolResult.success("Ego view captured", BridgeJson.egoView(view.get()).toString());
        }
        int maxChars = parseMaxChars(args, CompactViewFormatter.DEFAULT_EGO_MAX_CHARS, MAX_EGO_CHARS);
        String compact = CompactViewFormatter.formatEgoView(
            view.get(),
            bridge.currentStatus().orElse(null),
            bridge.bodyStatus(),
            maxChars
        );
        return ToolResult.success(compact, null);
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
        String detail = parseDetail(args);
        if ("compact".equals(detail)) {
            int maxChars = parseMaxChars(args, CompactViewFormatter.DEFAULT_MAP_MAX_CHARS, MAX_MAP_CHARS);
            List<Landmark> dimLandmarks = store.listLandmarks().stream()
                .filter(l -> l.dimension().equals(dimension))
                .toList();
            String compact = CompactViewFormatter.formatSpatialMap(dimension, center, radius, matches, dimLandmarks, maxChars);
            return ToolResult.success(compact, null);
        }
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

    private static ToolResult handleGetBodyStatus(Mine3DWorldBridge bridge) {
        return ToolResult.success("Body status captured", BridgeJson.bodyStatus(bridge.bodyStatus()).toString());
    }

    private static ToolResult handleGetBuildProgress(Mine3DWorldBridge bridge) {
        return ToolResult.success("Build progress captured", BridgeJson.buildProgress(bridge.buildProgress()).toString());
    }

    private static ToolResult handlePlanBlueprint(Gson builderGson, BlueprintStore blueprintStore, JsonObject args) {
        if (!hasNonNull(args, "ops") || !args.get("ops").isJsonArray()) {
            throw new IllegalArgumentException("ops must be a JSON array");
        }
        String id = hasNonNull(args, "id")
            ? requireNonBlankString(args, "id")
            : "bp-" + UUID.randomUUID().toString().substring(0, 8);
        String name = hasNonNull(args, "name")
            ? requireNonBlankString(args, "name")
            : "Planned Blueprint";
        List<GeometryOp> ops = new ArrayList<>();
        for (JsonElement element : args.getAsJsonArray("ops")) {
            if (!element.isJsonObject()) {
                throw new IllegalArgumentException("Each op must be a JSON object");
            }
            ops.add(builderGson.fromJson(element, GeometryOp.class));
        }
        Blueprint blueprint = BlueprintCompiler.compile(id, name, ops);
        blueprintStore.put(blueprint);
        JsonObject summary = BridgeJson.blueprintSummary(blueprint, MaterialManifest.fromBlueprint(blueprint));
        return ToolResult.success("Blueprint planned: " + blueprint.id(), summary.toString());
    }

    private static ToolResult handleBuildMacroCastle(
        Mine3DWorldBridge bridge,
        BlueprintStore blueprintStore,
        JsonObject args
    ) {
        String style = hasNonNull(args, "style") ? requireNonBlankString(args, "style") : "medieval";
        int width = parseIntInRange(args, "width", DEFAULT_CASTLE_SIZE, MIN_CASTLE_SIZE, MAX_CASTLE_SIZE);
        int depth = parseIntInRange(args, "depth", DEFAULT_CASTLE_SIZE, MIN_CASTLE_SIZE, MAX_CASTLE_SIZE);
        int wallHeight = parseIntInRange(args, "wall_height", DEFAULT_CASTLE_WALL_HEIGHT, MIN_CASTLE_WALL_HEIGHT, MAX_CASTLE_WALL_HEIGHT);
        int towerCount = parseIntInRange(args, "tower_count", DEFAULT_CASTLE_TOWERS, 0, MAX_CASTLE_TOWERS);
        int keepFloors = parseIntInRange(args, "keep_floors", DEFAULT_CASTLE_KEEP_FLOORS, MIN_CASTLE_KEEP_FLOORS, MAX_CASTLE_KEEP_FLOORS);
        Map<String, String> palette = parseStringMap(args, "palette");
        boolean useFlatSite = hasNonNull(args, "use_flat_site") && args.get("use_flat_site").getAsBoolean();
        boolean execute = !hasNonNull(args, "execute") || args.get("execute").getAsBoolean();
        String mode = parseBuildMode(args);

        CastleSpec spec = new CastleSpec(style, width, depth, wallHeight, towerCount, keepFloors, palette);
        Blueprint blueprint = CastleMacro.generate(spec);
        blueprintStore.put(blueprint);
        JsonObject summary = BridgeJson.blueprintSummary(blueprint, MaterialManifest.fromBlueprint(blueprint));

        if (!execute) {
            summary.addProperty("executed", false);
            return ToolResult.success("Castle planned: " + blueprint.id(), summary.toString());
        }
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        BlockPos3i anchor;
        if (hasObject(args, "anchor")) {
            anchor = parsePos(args.getAsJsonObject("anchor"));
        } else if (useFlatSite) {
            Optional<DimensionId> dimOpt = currentDimension(bridge);
            if (dimOpt.isEmpty()) {
                return worldNotReady();
            }
            Optional<BlockPos3i> site = bridge.spatialStore().findFlatSite(
                dimOpt.get(), spec.width(), spec.depth(), CASTLE_FLAT_SITE_MAX_SLOPE
            );
            if (site.isEmpty()) {
                return blueprintError(
                    "NO_FLAT_SITE",
                    "No flat site found for castle footprint " + spec.width() + "x" + spec.depth(),
                    blueprint.id()
                );
            }
            anchor = site.get();
        } else {
            Optional<BlockPos3i> forward = offsetForward(bridge, CASTLE_FORWARD_OFFSET);
            if (forward.isEmpty()) {
                return worldNotReady();
            }
            anchor = forward.get();
        }

        ToolResult execResult = "survival".equals(mode)
            ? bridge.executeSurvivalBlueprint(blueprint, anchor)
            : bridge.executeCreativeBlueprint(blueprint, anchor);
        if (!execResult.ok()) {
            return execResult;
        }
        mergeJsonObjectIfAbsent(summary, execResult.payloadJson());
        summary.add("anchor", BridgeJson.pos(anchor));
        summary.addProperty("mode", mode);
        summary.addProperty("executed", true);
        return ToolResult.success(execResult.summary(), summary.toString());
    }

    private static ToolResult handleExecuteBlueprint(
        Mine3DWorldBridge bridge,
        BlueprintStore blueprintStore,
        JsonObject args
    ) {
        String blueprintId = requireNonBlankString(args, "blueprint_id");
        Optional<Blueprint> blueprintOpt = blueprintStore.get(blueprintId);
        if (blueprintOpt.isEmpty()) {
            return ToolResult.failure("Blueprint not found: " + blueprintId, "BLUEPRINT_NOT_FOUND");
        }
        String mode = parseBuildMode(args);
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        BlockPos3i anchor;
        if (hasObject(args, "anchor")) {
            anchor = parsePos(args.getAsJsonObject("anchor"));
        } else {
            Optional<BlockPos3i> forward = offsetForward(bridge, BLUEPRINT_FORWARD_OFFSET);
            if (forward.isEmpty()) {
                return worldNotReady();
            }
            anchor = forward.get();
        }
        ToolResult execResult = "survival".equals(mode)
            ? bridge.executeSurvivalBlueprint(blueprintOpt.get(), anchor)
            : bridge.executeCreativeBlueprint(blueprintOpt.get(), anchor);
        if (!execResult.ok()) {
            return execResult;
        }
        JsonObject payload = new JsonObject();
        mergeJsonObjectIfAbsent(payload, execResult.payloadJson());
        if (!payload.has("blueprintId")) {
            payload.addProperty("blueprintId", blueprintId);
        }
        if (!payload.has("anchor")) {
            payload.add("anchor", BridgeJson.pos(anchor));
        }
        if (!payload.has("mode")) {
            payload.addProperty("mode", mode);
        }
        return ToolResult.success(execResult.summary(), payload.toString());
    }

    private static ToolResult handleExportBlueprint(
        Mine3DWorldBridge bridge,
        BlueprintStore blueprintStore,
        JsonObject args
    ) {
        String blueprintId = requireNonBlankString(args, "blueprint_id");
        Optional<Blueprint> blueprintOpt = blueprintStore.get(blueprintId);
        if (blueprintOpt.isEmpty()) {
            return ToolResult.failure("Blueprint not found: " + blueprintId, "BLUEPRINT_NOT_FOUND");
        }
        String filename = requireNonBlankString(args, "filename");
        String format = requireNonBlankString(args, "format");
        if (!EXPORT_FORMATS.contains(format)) {
            throw new IllegalArgumentException("format must be one of json, schem_v2, schem_v3, litematic");
        }
        SchematicFileStore store = new SchematicFileStore(bridge.schematicsDirectory());
        try {
            Path saved = store.save(filename, format, blueprintOpt.get());
            JsonObject payload = new JsonObject();
            payload.addProperty("blueprintId", blueprintId);
            payload.addProperty("filename", saved.getFileName().toString());
            payload.addProperty("format", format);
            payload.addProperty("path", saved.toString());
            return ToolResult.success("Exported blueprint: " + saved.getFileName(), payload.toString());
        } catch (IllegalArgumentException e) {
            return ToolResult.failure(e.getMessage(), "INVALID_PATH");
        } catch (IOException e) {
            return ToolResult.failure(e.getMessage(), "EXPORT_FAILED");
        }
    }

    private static ToolResult handleImportBlueprint(
        Mine3DWorldBridge bridge,
        BlueprintStore blueprintStore,
        JsonObject args
    ) {
        String filename = requireNonBlankString(args, "filename");
        String format = hasNonNull(args, "format") ? requireNonBlankString(args, "format") : "auto";
        if (!IMPORT_FORMATS.contains(format)) {
            throw new IllegalArgumentException("format must be one of auto, json, schem_v2, schem_v3, litematic");
        }
        SchematicFileStore store = new SchematicFileStore(bridge.schematicsDirectory());
        try {
            store.resolveSafe(filename);
        } catch (IllegalArgumentException e) {
            return ToolResult.failure(e.getMessage(), "INVALID_PATH");
        }
        try {
            Blueprint blueprint = store.load(filename, format);
            blueprintStore.put(blueprint);
            JsonObject summary = BridgeJson.blueprintSummary(blueprint, MaterialManifest.fromBlueprint(blueprint));
            return ToolResult.success("Blueprint imported: " + blueprint.id(), summary.toString());
        } catch (IOException | JsonParseException | IllegalArgumentException e) {
            return ToolResult.failure(e.getMessage(), "IMPORT_FAILED");
        }
    }

    private static ToolResult handleMoveTo(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        Optional<DimensionId> dimOpt = currentDimension(bridge);
        if (dimOpt.isEmpty()) {
            return worldNotReady();
        }
        BlockPos3i target = parsePos(args);
        double radius = hasNonNull(args, "arrival_radius")
            ? args.get("arrival_radius").getAsDouble()
            : DEFAULT_ARRIVAL_RADIUS;
        if (!Double.isFinite(radius) || radius < 0.0) {
            throw new IllegalArgumentException("arrival_radius must be finite and >= 0");
        }
        return bridge.submitGoal(new Goal.TravelTo(dimOpt.get(), target, radius));
    }

    private static ToolResult handleFollowEntity(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        String entityId = requireNonBlankString(args, "entity_id");
        double distance = hasNonNull(args, "distance")
            ? args.get("distance").getAsDouble()
            : DEFAULT_FOLLOW_DISTANCE;
        if (!Double.isFinite(distance) || distance < 0.0) {
            throw new IllegalArgumentException("distance must be finite and >= 0");
        }
        return bridge.submitGoal(new Goal.FollowEntity(entityId, distance));
    }

    private static ToolResult handleExploreRadius(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        int radius = requireInt(args, "radius");
        if (radius < 1 || radius > MAX_EXPLORE_RADIUS) {
            throw new IllegalArgumentException("radius must be between 1 and " + MAX_EXPLORE_RADIUS);
        }
        BlockPos3i center;
        if (hasObject(args, "center")) {
            center = parsePos(args.getAsJsonObject("center"));
        } else {
            Optional<BlockPos3i> posOpt = currentPosition(bridge);
            if (posOpt.isEmpty()) {
                return worldNotReady();
            }
            center = posOpt.get();
        }
        return bridge.submitGoal(new Goal.ExploreRadius(center, radius));
    }

    private static ToolResult handleGatherResource(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        String itemId = requireNonBlankString(args, "item_id");
        int count = hasNonNull(args, "count") ? args.get("count").getAsInt() : 1;
        if (count < 1 || count > MAX_GATHER_COUNT) {
            throw new IllegalArgumentException("count must be between 1 and " + MAX_GATHER_COUNT);
        }
        return bridge.submitGoal(new Goal.GatherMaterials(Map.of(itemId, count)));
    }

    private static ToolResult handleEquipItem(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        String itemId = requireNonBlankString(args, "item_id");
        String hand = hasNonNull(args, "hand") ? requireNonBlankString(args, "hand") : "main";
        if (!EQUIP_HANDS.contains(hand)) {
            throw new IllegalArgumentException("hand must be 'main' or 'offhand'");
        }
        return bridge.equipItem(itemId, hand);
    }

    private static ToolResult handleEquipArmor(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        boolean autoBest = !hasNonNull(args, "auto_best") || args.get("auto_best").getAsBoolean();
        String itemId = null;
        if (!autoBest || hasNonNull(args, "item_id")) {
            itemId = requireNonBlankString(args, "item_id");
        }
        return bridge.equipArmor(autoBest, itemId);
    }

    private static ToolResult handleDropItem(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        String itemId = requireNonBlankString(args, "item_id");
        int count = parseIntInRange(args, "count", 1, 1, MAX_TRANSFER_COUNT);
        String towardPlayer = hasNonNull(args, "toward_player") ? requireNonBlankString(args, "toward_player") : null;
        return bridge.dropItem(itemId, count, towardPlayer);
    }

    private static ToolResult handleChestTransfer(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        if (!hasObject(args, "pos")) {
            throw new IllegalArgumentException("pos is required");
        }
        BlockPos3i pos = parsePos(args.getAsJsonObject("pos"));
        String action = requireNonBlankString(args, "action");
        if (!CHEST_ACTIONS.contains(action)) {
            throw new IllegalArgumentException("action must be 'take' or 'store'");
        }
        String itemId = requireNonBlankString(args, "item_id");
        int count = requireInt(args, "count");
        if (count < 1 || count > MAX_TRANSFER_COUNT) {
            throw new IllegalArgumentException("count must be between 1 and " + MAX_TRANSFER_COUNT);
        }
        return bridge.chestTransfer(pos, action, itemId, count);
    }

    private static ToolResult handleCraftItem(Mine3DWorldBridge bridge, JsonObject args) {
        if (!bridge.isWorldReady()) {
            return worldNotReady();
        }
        String itemId = requireNonBlankString(args, "item_id");
        int count = parseIntInRange(args, "count", 1, 1, MAX_CRAFT_COUNT);
        boolean useNearbyTable = !hasNonNull(args, "use_nearby_table") || args.get("use_nearby_table").getAsBoolean();
        return bridge.craftItem(itemId, count, useNearbyTable);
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

    private static Optional<Facing> currentFacing(Mine3DWorldBridge bridge) {
        return bridge.currentStatus().map(PlayerStatusSnapshot::facing)
            .or(() -> bridge.currentEgoView().map(EgoView::facing));
    }

    private static Optional<BlockPos3i> offsetForward(Mine3DWorldBridge bridge, int blocks) {
        Optional<BlockPos3i> posOpt = currentPosition(bridge);
        Optional<Facing> facingOpt = currentFacing(bridge);
        if (posOpt.isEmpty() || facingOpt.isEmpty()) {
            return Optional.empty();
        }
        Facing facing = facingOpt.get();
        return Optional.of(posOpt.get().add(facing.dx() * blocks, 0, facing.dz() * blocks));
    }

    private static String parseBuildMode(JsonObject args) {
        if (!hasNonNull(args, "mode")) {
            return "creative";
        }
        String mode = args.get("mode").getAsString();
        if (!"creative".equals(mode) && !"survival".equals(mode)) {
            throw new IllegalArgumentException("mode must be 'creative' or 'survival'");
        }
        return mode;
    }

    private static int parseIntInRange(JsonObject args, String key, int defaultValue, int min, int max) {
        int value = hasNonNull(args, key) ? args.get(key).getAsInt() : defaultValue;
        if (value < min || value > max) {
            throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
        }
        return value;
    }

    private static Map<String, String> parseStringMap(JsonObject args, String key) {
        if (!hasNonNull(args, key)) {
            return Map.of();
        }
        if (!args.get(key).isJsonObject()) {
            throw new IllegalArgumentException(key + " must be a JSON object");
        }
        LinkedHashMap<String, String> map = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : args.getAsJsonObject(key).entrySet()) {
            JsonElement value = entry.getValue();
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(key + "." + entry.getKey() + " must be a string");
            }
            map.put(entry.getKey(), value.getAsString());
        }
        return map;
    }

    private static void mergeJsonObjectIfAbsent(JsonObject target, String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return;
        }
        try {
            JsonElement parsed = JsonParser.parseString(payloadJson);
            if (parsed.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : parsed.getAsJsonObject().entrySet()) {
                    if (!target.has(entry.getKey())) {
                        target.add(entry.getKey(), entry.getValue());
                    }
                }
            }
        } catch (JsonParseException ignored) {
        }
    }

    private static ToolResult blueprintError(String errorCode, String message, String blueprintId) {
        JsonObject payload = new JsonObject();
        payload.addProperty("errorCode", errorCode);
        payload.addProperty("message", message);
        payload.addProperty("blueprintId", blueprintId);
        return new ToolResult(false, message, payload.toString(), errorCode);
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

    private static String parseDetail(JsonObject args) {
        if (!hasNonNull(args, "detail")) {
            return "compact";
        }
        String detail = args.get("detail").getAsString();
        if (!"compact".equals(detail) && !"raw".equals(detail)) {
            throw new IllegalArgumentException("detail must be 'compact' or 'raw'");
        }
        return detail;
    }

    private static int parseMaxChars(JsonObject args, int defaultValue, int maxAllowed) {
        if (!hasNonNull(args, "max_chars")) {
            return defaultValue;
        }
        return Math.max(MIN_MAX_CHARS, Math.min(args.get("max_chars").getAsInt(), maxAllowed));
    }

    private static String requireNonBlankString(JsonObject obj, String key) {
        if (!hasNonNull(obj, key)) {
            throw new IllegalArgumentException(key + " is required");
        }
        String value = obj.get(key).getAsString();
        if (value.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return value;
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
