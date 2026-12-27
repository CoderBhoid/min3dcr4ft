package dev.mine3d.bridge.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.mine3d.body.Goal;
import dev.mine3d.bridge.runtime.BodyStatusSnapshot;
import dev.mine3d.bridge.runtime.BuildProgressSnapshot;
import dev.mine3d.bridge.runtime.InventorySlot;
import dev.mine3d.bridge.runtime.LidarHit;
import dev.mine3d.bridge.runtime.LidarRequest;
import dev.mine3d.bridge.runtime.LidarResult;
import dev.mine3d.bridge.runtime.Mine3DWorldBridge;
import dev.mine3d.bridge.runtime.PlayerStatusSnapshot;
import dev.mine3d.bridge.spi.AddonRegistry;
import dev.mine3d.bridge.spi.ToolResult;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.EphemeralEventBuffer;
import dev.mine3d.spatial.ExposedVoxel;
import dev.mine3d.spatial.Facing;
import dev.mine3d.spatial.FeatureTag;
import dev.mine3d.spatial.InnerShell;
import dev.mine3d.spatial.Landmark;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SpatialMemoryStore;
import dev.mine3d.spatial.SurfaceColumn;
import dev.mine3d.spatial.WorldEvent;
import dev.mine3d.spatial.WorldId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbeddedMcpServerTest {
    private static final DimensionId OVERWORLD = new DimensionId("minecraft:overworld");

    @TempDir
    Path schematicsDir;

    @Test
    void rejectsNonLoopbackHostByDefault() {
        assertThrows(IllegalArgumentException.class, () -> new McpServerConfig(
            "0.0.0.0", 0, 30, 256, 128, 64.0, true, false, 2000L, 300L, Set.of(), 1500L
        ));
        assertThrows(IllegalArgumentException.class, () -> new McpServerConfig(
            "192.168.1.50", 0, 30, 256, 128, 64.0, true, false, 2000L, 300L, Set.of(), 1500L
        ));
        McpServerConfig allowed = new McpServerConfig(
            "0.0.0.0", 0, 30, 256, 128, 64.0, true, true, 2000L, 300L, Set.of(), 1500L
        );
        assertEquals("0.0.0.0", allowed.host());
    }

    @Test
    void servesMcpLifecycleAllTwentySevenToolsSseRateLimitAndReleasesPort() throws Exception {
        FakeWorldBridge bridge = new FakeWorldBridge(schematicsDir);
        AddonRegistry registry = new AddonRegistry();
        McpServerConfig config = new McpServerConfig(
            "127.0.0.1", 0, 50, 128, 16, 48.0, true, false, 2000L, 300L, Set.of("say"), 1500L
        );
        BlueprintStore blueprintStore = new BlueprintStore();
        CoreMcpTools.register(registry, bridge, config, blueprintStore);
        SseEventHub hub = new SseEventHub(8);
        AtomicInteger activeCalls = new AtomicInteger();
        AtomicInteger idleCalls = new AtomicInteger();
        McpSessionListener listener = new McpSessionListener() {
            @Override
            public void onSessionActive() {
                activeCalls.incrementAndGet();
            }

            @Override
            public void onNoActiveSessions() {
                idleCalls.incrementAndGet();
            }
        };

        int firstPort;
        try (EmbeddedMcpServer server = new EmbeddedMcpServer(config, registry, bridge, hub, listener);
             HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            server.start();
            assertTrue(server.isRunning());
            firstPort = server.boundPort();
            assertTrue(firstPort > 0);
            URI base = URI.create("http://127.0.0.1:" + firstPort);

            HttpResponse<String> health = client.send(
                HttpRequest.newBuilder(base.resolve("/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, health.statusCode());
            JsonObject healthJson = JsonParser.parseString(health.body()).getAsJsonObject();
            assertTrue(healthJson.get("ok").getAsBoolean());
            assertTrue(healthJson.get("worldReady").getAsBoolean());
            assertEquals(firstPort, healthJson.get("port").getAsInt());

            HttpResponse<String> init = postJsonRpc(client, base, null, """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1.0"}}}
                """);
            assertEquals(200, init.statusCode());
            String sessionId = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
            assertFalse(sessionId.isBlank());
            assertEquals(1, activeCalls.get());
            assertEquals(1, server.activeSessionCount());
            JsonObject initResult = JsonParser.parseString(init.body()).getAsJsonObject().getAsJsonObject("result");
            assertEquals("2025-03-26", initResult.get("protocolVersion").getAsString());
            assertEquals("mine3d", initResult.getAsJsonObject("serverInfo").get("name").getAsString());

            HttpResponse<String> initialized = postJsonRpc(client, base, sessionId, """
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                """);
            assertEquals(202, initialized.statusCode());

            HttpResponse<String> ping = postJsonRpc(client, base, sessionId, """
                {"jsonrpc":"2.0","id":2,"method":"ping"}
                """);
            assertEquals(200, ping.statusCode());
            assertTrue(JsonParser.parseString(ping.body()).getAsJsonObject().getAsJsonObject("result").isEmpty());

            HttpResponse<String> listResp = postJsonRpc(client, base, sessionId, """
                {"jsonrpc":"2.0","id":3,"method":"tools/list"}
                """);
            assertEquals(200, listResp.statusCode());
            JsonArray tools = JsonParser.parseString(listResp.body()).getAsJsonObject()
                .getAsJsonObject("result").getAsJsonArray("tools");
            Set<String> toolNames = new java.util.HashSet<>();
            JsonObject exportSchema = null;
            JsonObject importSchema = null;
            for (JsonElement el : tools) {
                JsonObject obj = el.getAsJsonObject();
                String name = obj.get("name").getAsString();
                toolNames.add(name);
                JsonObject schema = obj.getAsJsonObject("inputSchema");
                assertTrue(obj.get("inputSchema").isJsonObject());
                if ("export_blueprint".equals(name)) {
                    exportSchema = schema;
                } else if ("import_blueprint".equals(name)) {
                    importSchema = schema;
                }
            }
            assertEquals(27, toolNames.size());
            assertEquals(Set.of(
                "get_ego_view",
                "query_spatial_map",
                "poll_ephemeral_events",
                "lidar_scan",
                "find_flat_site",
                "tag_landmark",
                "get_inventory_and_status",
                "send_chat",
                "move_to",
                "follow_entity",
                "explore_radius",
                "gather_resource",
                "stop_action",
                "get_body_status",
                "get_build_progress",
                "plan_blueprint",
                "build_macro_castle",
                "execute_blueprint",
                "resume_survival_build",
                "undo_last_creative_build",
                "export_blueprint",
                "import_blueprint",
                "equip_item",
                "equip_armor",
                "drop_item",
                "chest_transfer",
                "craft_item"
            ), toolNames);
            assertNotNull(exportSchema);
            assertNotNull(importSchema);
            assertTrue(enumContains(exportSchema.getAsJsonObject("properties").getAsJsonObject("format").getAsJsonArray("enum"), "litematic"));
            assertTrue(enumContains(importSchema.getAsJsonObject("properties").getAsJsonObject("format").getAsJsonArray("enum"), "litematic"));

            JsonObject egoCompactResult = callToolRaw(client, base, sessionId, 10, "get_ego_view", "{}");
            assertFalse(egoCompactResult.get("isError").getAsBoolean());
            String egoCompactText = egoCompactResult.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
            assertTrue(egoCompactText.length() <= CompactViewFormatter.DEFAULT_EGO_MAX_CHARS);
            assertTrue(egoCompactText.contains("@"), egoCompactText);

            JsonObject ego = callToolOk(client, base, sessionId, 101, "get_ego_view", "{\"detail\":\"raw\"}");
            assertEquals(64, ego.getAsJsonObject("agentPos").get("y").getAsInt());
            assertEquals("EAST", ego.get("facing").getAsString());
            assertEquals(1, ego.getAsJsonArray("inner").size());

            JsonObject tagged = callToolOk(client, base, sessionId, 11, "tag_landmark",
                "{\"name\":\"camp\",\"pos\":{\"x\":2,\"y\":64,\"z\":3},\"notes\":\"spawn camp\"}");
            assertEquals("camp", tagged.get("name").getAsString());
            assertTrue(bridge.spatialStore().getLandmark("camp").isPresent());

            JsonObject mapCompactResult = callToolRaw(client, base, sessionId, 12, "query_spatial_map",
                "{\"landmark\":\"camp\",\"radius\":24,\"filter\":\"flat_clearing\"}");
            assertFalse(mapCompactResult.get("isError").getAsBoolean());
            String mapCompactText = mapCompactResult.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
            assertTrue(mapCompactText.length() <= CompactViewFormatter.DEFAULT_MAP_MAX_CHARS);
            assertTrue(mapCompactText.contains("(0,4,0)"), mapCompactText);

            JsonObject mapQuery = callToolOk(client, base, sessionId, 121, "query_spatial_map",
                "{\"landmark\":\"camp\",\"radius\":24,\"filter\":\"flat_clearing\",\"detail\":\"raw\"}");
            assertEquals(1, mapQuery.get("count").getAsInt());

            bridge.eventBuffer().push(new WorldEvent.AudioPing("minecraft:entity.zombie.ambient", "left", 6.5, 100L));
            JsonObject eventsPeek = callToolOk(client, base, sessionId, 13, "poll_ephemeral_events",
                "{\"drain\":false,\"limit\":10}");
            assertEquals(1, eventsPeek.getAsJsonArray("events").size());
            JsonObject eventsDrain = callToolOk(client, base, sessionId, 14, "poll_ephemeral_events",
                "{\"drain\":true,\"limit\":10}");
            assertEquals(1, eventsDrain.getAsJsonArray("events").size());
            assertEquals(0, bridge.eventBuffer().size());

            JsonObject lidar = callToolOk(client, base, sessionId, 15, "lidar_scan",
                "{\"horizontalCount\":4,\"pitch\":5.0,\"max_dist\":32}");
            assertEquals(4, lidar.getAsJsonArray("hits").size());
            assertEquals(4, bridge.lastLidarRequest.get().rays().size());
            assertEquals(32.0, bridge.lastLidarRequest.get().maxDistance());

            JsonObject flat = callToolOk(client, base, sessionId, 16, "find_flat_site",
                "{\"width\":4,\"depth\":4,\"max_slope\":1}");
            assertTrue(flat.get("found").getAsBoolean());
            assertEquals(64, flat.getAsJsonObject("pos").get("y").getAsInt());

            JsonObject status = callToolOk(client, base, sessionId, 17, "get_inventory_and_status", "{}");
            assertEquals(18.0, status.get("health").getAsDouble());
            assertEquals(1, status.getAsJsonArray("inventory").size());
            assertEquals("minecraft:oak_planks", status.getAsJsonArray("inventory").get(0).getAsJsonObject().get("itemId").getAsString());

            JsonObject chat = callToolOk(client, base, sessionId, 18, "send_chat",
                "{\"message\":\"hello mine3d\"}");
            assertTrue(chat.get("sent").getAsBoolean());
            assertEquals(List.of("hello mine3d"), bridge.sentMessages);

            JsonObject blockedChat = callToolRaw(client, base, sessionId, 19, "send_chat",
                "{\"message\":\"/op hacker\"}");
            assertTrue(blockedChat.get("isError").getAsBoolean());

            JsonObject moveTo = callToolOk(client, base, sessionId, 191, "move_to",
                "{\"x\":12,\"y\":65,\"z\":-4,\"arrival_radius\":2.0}");
            assertTrue(moveTo.get("accepted").getAsBoolean());
            assertEquals(new Goal.TravelTo(OVERWORLD, new BlockPos3i(12, 65, -4), 2.0), bridge.lastGoal.get());

            JsonObject follow = callToolOk(client, base, sessionId, 192, "follow_entity",
                "{\"entity_id\":\"villager-1\",\"distance\":4.5}");
            assertTrue(follow.get("accepted").getAsBoolean());
            assertEquals(new Goal.FollowEntity("villager-1", 4.5), bridge.lastGoal.get());

            JsonObject explore = callToolOk(client, base, sessionId, 193, "explore_radius",
                "{\"radius\":32}");
            assertTrue(explore.get("accepted").getAsBoolean());
            assertEquals(new Goal.ExploreRadius(new BlockPos3i(2, 64, 3), 32), bridge.lastGoal.get());

            JsonObject gather = callToolOk(client, base, sessionId, 194, "gather_resource",
                "{\"item_id\":\"minecraft:oak_log\",\"count\":8}");
            assertTrue(gather.get("accepted").getAsBoolean());
            assertEquals(new Goal.GatherMaterials(Map.of("minecraft:oak_log", 8)), bridge.lastGoal.get());

            bridge.currentBodyStatus.set(new BodyStatusSnapshot(
                "GATHERING", "GatherMaterials(oak_log x8)", new BlockPos3i(5, 64, 5), 3, 1, "AVOID_FIRE", null, 12L
            ));
            JsonObject bodyStatus = callToolOk(client, base, sessionId, 195, "get_body_status", "{}");
            assertEquals("GATHERING", bodyStatus.get("state").getAsString());
            assertEquals(3, bodyStatus.get("remainingWaypoints").getAsInt());
            assertEquals(1, bodyStatus.get("stuckRetries").getAsInt());
            assertEquals("AVOID_FIRE", bodyStatus.get("activeReflex").getAsString());
            assertEquals(5, bodyStatus.getAsJsonObject("currentWaypoint").get("x").getAsInt());

            JsonObject stopped = callToolOk(client, base, sessionId, 196, "stop_action", "{}");
            assertTrue(stopped.get("stopped").getAsBoolean());
            assertEquals(1, bridge.stopActionCalls.get());

            JsonObject unknownMethod = JsonParser.parseString(postJsonRpc(client, base, sessionId, """
                {"jsonrpc":"2.0","id":20,"method":"nonexistent"}
                """).body()).getAsJsonObject();
            assertEquals(-32601, unknownMethod.getAsJsonObject("error").get("code").getAsInt());

            JsonObject malformed = JsonParser.parseString(postJsonRpc(client, base, sessionId, "{bad").body()).getAsJsonObject();
            assertEquals(-32700, malformed.getAsJsonObject("error").get("code").getAsInt());

            bridge.worldReady.set(false);
            JsonObject notReady = callToolRaw(client, base, sessionId, 21, "get_ego_view", "{}");
            assertTrue(notReady.get("isError").getAsBoolean());
            assertTrue(notReady.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("WORLD_NOT_READY"));
            bridge.worldReady.set(true);

            HttpResponse<InputStream> sseResp = client.send(
                HttpRequest.newBuilder(base.resolve("/mcp/sse")).GET().header("Accept", "text/event-stream").build(),
                HttpResponse.BodyHandlers.ofInputStream()
            );
            assertEquals(200, sseResp.statusCode());
            assertTrue(sseResp.headers().firstValue("Content-Type").orElse("").contains("text/event-stream"));
            try (InputStream sseIn = sseResp.body();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(sseIn, StandardCharsets.UTF_8))) {
                List<String> readyFrame = readSseFrame(reader);
                assertTrue(readyFrame.stream().anyMatch(line -> line.equals("event: ready")));

                CompletableFuture<List<String>> nextFrame = CompletableFuture.supplyAsync(() -> {
                    try {
                        return readSseFrame(reader);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
                hub.publish(new WorldEvent.AudioPing("minecraft:block.chest.open", "front-right", 4.2, 123L));
                List<String> eventFrame = nextFrame.get(3, TimeUnit.SECONDS);
                assertTrue(eventFrame.stream().anyMatch(line -> line.equals("event: world_event")));
                String dataLine = eventFrame.stream().filter(line -> line.startsWith("data: ")).findFirst().orElseThrow();
                assertTrue(dataLine.contains("minecraft:block.chest.open"));
                assertTrue(dataLine.contains("front-right"));
            }

            HttpResponse<String> deleted = client.send(
                HttpRequest.newBuilder(base.resolve("/mcp"))
                    .DELETE()
                    .header("Mcp-Session-Id", sessionId)
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertTrue(deleted.statusCode() == 200 || deleted.statusCode() == 204);
            assertEquals(0, server.activeSessionCount());
            assertEquals(1, idleCalls.get());
        }

        McpServerConfig rebindConfig = new McpServerConfig(
            "127.0.0.1", firstPort, 2, 128, 16, 48.0, true, false, 2000L, 300L, Set.of(), 1500L
        );
        try (EmbeddedMcpServer rebound = new EmbeddedMcpServer(rebindConfig, registry, bridge, new SseEventHub(4));
             HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            rebound.start();
            assertEquals(firstPort, rebound.boundPort());
            URI base = URI.create("http://127.0.0.1:" + firstPort);

            assertEquals(200, postJsonRpc(client, base, null, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}").statusCode());
            assertEquals(200, postJsonRpc(client, base, null, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}").statusCode());
            HttpResponse<String> limited = postJsonRpc(client, base, null, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}");
            assertEquals(429, limited.statusCode());
            assertEquals(-32029, JsonParser.parseString(limited.body()).getAsJsonObject()
                .getAsJsonObject("error").get("code").getAsInt());
        }
    }

    @Test
    void servesBuilderToolsAndSchematicRoundTrips() throws Exception {
        FakeWorldBridge bridge = new FakeWorldBridge(schematicsDir);
        AddonRegistry registry = new AddonRegistry();
        McpServerConfig config = new McpServerConfig(
            "127.0.0.1", 0, 50, 128, 16, 48.0, true, false, 2000L, 300L, Set.of("say"), 1500L
        );
        BlueprintStore blueprintStore = new BlueprintStore();
        CoreMcpTools.register(registry, bridge, config, blueprintStore);

        try (EmbeddedMcpServer server = new EmbeddedMcpServer(config, registry, bridge, new SseEventHub(4));
             HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            server.start();
            URI base = URI.create("http://127.0.0.1:" + server.boundPort());
            HttpResponse<String> init = postJsonRpc(client, base, null, """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"builder-test","version":"1.0"}}}
                """);
            String sessionId = init.headers().firstValue("Mcp-Session-Id").orElseThrow();

            String planArgs = """
                {
                  "id": "cabin-1",
                  "name": "Test Cabin",
                  "ops": [
                    {
                      "type": "hollow_box",
                      "min": "0,0,0",
                      "max": "4,3,4",
                      "material": {"blockId": "minecraft:oak_planks"},
                      "thickness": 1
                    },
                    {
                      "type": "doorway",
                      "pos": "2,1,4",
                      "facing": "north",
                      "doorMaterial": {"blockId": "minecraft:oak_door"},
                      "frameMaterial": {"blockId": "minecraft:oak_log"}
                    }
                  ]
                }
                """;
            JsonObject planned = callToolOk(client, base, sessionId, 10, "plan_blueprint", planArgs);
            assertEquals("cabin-1", planned.get("blueprintId").getAsString());
            assertEquals("Test Cabin", planned.get("name").getAsString());
            assertEquals(5, planned.get("sizeX").getAsInt());
            assertEquals(4, planned.get("sizeY").getAsInt());
            assertEquals(5, planned.get("sizeZ").getAsInt());
            assertTrue(planned.get("blockCount").getAsInt() > 0);
            assertEquals(1, planned.getAsJsonObject("materials").get("minecraft:oak_door").getAsInt());
            assertTrue(blueprintStore.get("cabin-1").isPresent());
            assertEquals(1, blueprintStore.size());
            assertEquals(List.of("cabin-1"), blueprintStore.listIds());

            JsonObject castleInvalid = callToolRaw(client, base, sessionId, 11, "build_macro_castle",
                "{\"width\":500,\"depth\":21}");
            assertTrue(castleInvalid.get("isError").getAsBoolean());
            assertTrue(castleInvalid.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("INVALID_ARGS"));
            assertEquals(0, bridge.executeCalls.get());

            JsonObject castlePlanOnly = callToolOk(client, base, sessionId, 12, "build_macro_castle",
                "{\"style\":\"keep\",\"width\":15,\"depth\":15,\"wall_height\":5,\"tower_count\":2,\"keep_floors\":1,\"execute\":false}");
            assertEquals(0, bridge.executeCalls.get());
            String planOnlyId = castlePlanOnly.get("blueprintId").getAsString();
            assertTrue(blueprintStore.get(planOnlyId).isPresent());

            JsonObject castleExec = callToolOk(client, base, sessionId, 13, "build_macro_castle",
                "{\"style\":\"medieval\",\"width\":15,\"depth\":15,\"wall_height\":5,\"tower_count\":4,\"keep_floors\":2,\"execute\":true,\"mode\":\"creative\"}");
            String castleId = castleExec.get("blueprintId").getAsString();
            assertEquals(1, bridge.executeCalls.get());
            assertEquals(castleId, bridge.lastExecutedBlueprint.get().id());
            assertEquals(new BlockPos3i(8, 64, 3), bridge.lastExecutedAnchor.get());
            assertEquals(8, castleExec.getAsJsonObject("anchor").get("x").getAsInt());
            assertTrue(castleExec.get("blockCount").getAsInt() > 0);
            assertTrue(castleExec.getAsJsonObject("materials").size() > 0);

            JsonObject castleSurvivalPlanOnly = callToolOk(client, base, sessionId, 140, "build_macro_castle",
                "{\"style\":\"fort\",\"width\":15,\"depth\":15,\"execute\":false,\"mode\":\"survival\"}");
            String survivalPlanOnlyId = castleSurvivalPlanOnly.get("blueprintId").getAsString();
            assertFalse(castleSurvivalPlanOnly.get("executed").getAsBoolean());
            assertTrue(blueprintStore.get(survivalPlanOnlyId).isPresent());
            assertEquals(0, bridge.survivalExecuteCalls.get());

            JsonObject castleSurvival = callToolOk(client, base, sessionId, 14, "build_macro_castle",
                "{\"style\":\"fort\",\"width\":15,\"depth\":15,\"execute\":true,\"mode\":\"survival\"}");
            String survivalCastleId = castleSurvival.get("blueprintId").getAsString();
            assertTrue(blueprintStore.get(survivalCastleId).isPresent());
            assertEquals(1, bridge.executeCalls.get());
            assertEquals(1, bridge.survivalExecuteCalls.get());
            assertEquals(survivalCastleId, bridge.lastSurvivalBlueprint.get().id());
            assertEquals(new BlockPos3i(8, 64, 3), bridge.lastSurvivalAnchor.get());
            assertEquals("sjob-1", castleSurvival.get("jobId").getAsString());
            assertEquals("survival", castleSurvival.get("mode").getAsString());
            assertTrue(castleSurvival.get("executed").getAsBoolean());
            assertEquals(8, castleSurvival.getAsJsonObject("anchor").get("x").getAsInt());

            JsonObject missingBp = callToolRaw(client, base, sessionId, 15, "execute_blueprint",
                "{\"blueprint_id\":\"does-not-exist\"}");
            assertTrue(missingBp.get("isError").getAsBoolean());
            assertTrue(missingBp.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("BLUEPRINT_NOT_FOUND"));

            JsonObject survivalExec = callToolOk(client, base, sessionId, 16, "execute_blueprint",
                "{\"blueprint_id\":\"cabin-1\",\"mode\":\"survival\"}");
            assertEquals(1, bridge.executeCalls.get());
            assertEquals(2, bridge.survivalExecuteCalls.get());
            assertEquals("cabin-1", bridge.lastSurvivalBlueprint.get().id());
            assertEquals(new BlockPos3i(6, 64, 3), bridge.lastSurvivalAnchor.get());
            assertEquals("sjob-2", survivalExec.get("jobId").getAsString());
            assertEquals("cabin-1", survivalExec.get("blueprintId").getAsString());
            assertEquals("survival", survivalExec.get("mode").getAsString());

            bridge.nextResumeResult.set(ToolResult.failure("No saved survival build", "NO_SAVED_BUILD"));
            JsonObject resumeMissing = callToolRaw(client, base, sessionId, 161, "resume_survival_build", "{}");
            assertTrue(resumeMissing.get("isError").getAsBoolean());
            assertTrue(resumeMissing.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("NO_SAVED_BUILD"));
            assertEquals(1, bridge.resumeCalls.get());

            bridge.nextResumeResult.set(ToolResult.success("Resumed survival build", "{\"jobId\":\"sjob-2\",\"resumed\":true}"));
            JsonObject resumeOk = callToolOk(client, base, sessionId, 162, "resume_survival_build", "{}");
            assertTrue(resumeOk.get("resumed").getAsBoolean());
            assertEquals("sjob-2", resumeOk.get("jobId").getAsString());
            assertEquals(2, bridge.resumeCalls.get());

            JsonObject creativeExec = callToolOk(client, base, sessionId, 17, "execute_blueprint",
                "{\"blueprint_id\":\"cabin-1\",\"mode\":\"creative\"}");
            assertEquals(2, bridge.executeCalls.get());
            assertEquals("cabin-1", bridge.lastExecutedBlueprint.get().id());
            assertEquals(new BlockPos3i(6, 64, 3), bridge.lastExecutedAnchor.get());
            assertEquals("job-2", creativeExec.get("jobId").getAsString());

            JsonObject idleProgress = callToolOk(client, base, sessionId, 18, "get_build_progress", "{}");
            assertEquals("IDLE", idleProgress.get("state").getAsString());
            assertEquals("none", idleProgress.get("mode").getAsString());
            assertEquals(0, idleProgress.get("undoStackDepth").getAsInt());

            bridge.currentBuildProgress.set(new BuildProgressSnapshot(
                "job-2", "cabin-1", "creative", "BUILDING", 12, 60, 0, 5L, 4.5, "none", 1
            ));
            bridge.worldReady.set(false);
            JsonObject offlineProgress = callToolOk(client, base, sessionId, 19, "get_build_progress", "{}");
            assertEquals("job-2", offlineProgress.get("jobId").getAsString());
            assertEquals("BUILDING", offlineProgress.get("state").getAsString());
            assertEquals(12, offlineProgress.get("placedBlocks").getAsInt());
            assertEquals(60, offlineProgress.get("totalBlocks").getAsInt());
            assertEquals(1, offlineProgress.get("undoStackDepth").getAsInt());
            bridge.worldReady.set(true);

            JsonObject undoResp = callToolOk(client, base, sessionId, 20, "undo_last_creative_build", "{}");
            assertTrue(undoResp.get("undone").getAsBoolean());
            assertEquals(1, bridge.undoCalls.get());

            JsonObject traversalExport = callToolRaw(client, base, sessionId, 21, "export_blueprint",
                "{\"blueprint_id\":\"cabin-1\",\"filename\":\"../escape.schem\",\"format\":\"schem_v3\"}");
            assertTrue(traversalExport.get("isError").getAsBoolean());
            assertTrue(traversalExport.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("INVALID_PATH"));

            JsonObject traversalLitematicExport = callToolRaw(client, base, sessionId, 211, "export_blueprint",
                "{\"blueprint_id\":\"cabin-1\",\"filename\":\"../bad.litematic\",\"format\":\"litematic\"}");
            assertTrue(traversalLitematicExport.get("isError").getAsBoolean());
            assertTrue(traversalLitematicExport.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("INVALID_PATH"));

            JsonObject traversalImport = callToolRaw(client, base, sessionId, 22, "import_blueprint",
                "{\"filename\":\"../escape.schem\",\"format\":\"auto\"}");
            assertTrue(traversalImport.get("isError").getAsBoolean());
            assertTrue(traversalImport.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("INVALID_PATH"));

            JsonObject traversalLitematicImport = callToolRaw(client, base, sessionId, 221, "import_blueprint",
                "{\"filename\":\"../bad.litematic\",\"format\":\"auto\"}");
            assertTrue(traversalLitematicImport.get("isError").getAsBoolean());
            assertTrue(traversalLitematicImport.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("INVALID_PATH"));

            JsonObject missingImport = callToolRaw(client, base, sessionId, 23, "import_blueprint",
                "{\"filename\":\"missing.schem\",\"format\":\"auto\"}");
            assertTrue(missingImport.get("isError").getAsBoolean());
            assertTrue(missingImport.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("IMPORT_FAILED"));

            for (String[] spec : new String[][]{
                {"cabin-json.json", "json"},
                {"cabin-v2.schem", "schem_v2"},
                {"cabin-v3.schem", "schem_v3"},
                {"cabin-lite.litematic", "litematic"}
            }) {
                String filename = spec[0];
                String format = spec[1];
                JsonObject exported = callToolOk(client, base, sessionId, 30, "export_blueprint",
                    "{\"blueprint_id\":\"cabin-1\",\"filename\":\"" + filename + "\",\"format\":\"" + format + "\"}");
                assertEquals(filename, exported.get("filename").getAsString());
                assertTrue(Files.exists(schematicsDir.resolve(filename)));

                BlueprintStore freshStore = new BlueprintStore();
                AddonRegistry importRegistry = new AddonRegistry();
                CoreMcpTools.register(importRegistry, bridge, config, freshStore);
                try (EmbeddedMcpServer importServer = new EmbeddedMcpServer(config, importRegistry, bridge, new SseEventHub(4))) {
                    importServer.start();
                    URI importBase = URI.create("http://127.0.0.1:" + importServer.boundPort());
                    JsonObject imported = callToolOk(client, importBase, null, 40, "import_blueprint",
                        "{\"filename\":\"" + filename + "\",\"format\":\"auto\"}");
                    assertEquals("cabin-1", imported.get("blueprintId").getAsString());
                    assertEquals("Test Cabin", imported.get("name").getAsString());
                    assertEquals(planned.get("blockCount").getAsInt(), imported.get("blockCount").getAsInt());
                    assertEquals(1, imported.getAsJsonObject("materials").get("minecraft:oak_door").getAsInt());
                    assertTrue(freshStore.get("cabin-1").isPresent());
                }
            }

            BlueprintStore explicitLitematicStore = new BlueprintStore();
            AddonRegistry explicitLitematicRegistry = new AddonRegistry();
            CoreMcpTools.register(explicitLitematicRegistry, bridge, config, explicitLitematicStore);
            try (EmbeddedMcpServer importServer = new EmbeddedMcpServer(config, explicitLitematicRegistry, bridge, new SseEventHub(4))) {
                importServer.start();
                URI importBase = URI.create("http://127.0.0.1:" + importServer.boundPort());
                JsonObject imported = callToolOk(client, importBase, null, 41, "import_blueprint",
                    "{\"filename\":\"cabin-lite.litematic\",\"format\":\"litematic\"}");
                assertEquals("cabin-1", imported.get("blueprintId").getAsString());
                assertEquals(planned.get("blockCount").getAsInt(), imported.get("blockCount").getAsInt());
                assertTrue(explicitLitematicStore.get("cabin-1").isPresent());
            }
        }
    }

    @Test
    void servesSurvivalInventoryGearChestAndCraftingTools() throws Exception {
        FakeWorldBridge bridge = new FakeWorldBridge(schematicsDir);
        AddonRegistry registry = new AddonRegistry();
        McpServerConfig config = new McpServerConfig(
            "127.0.0.1", 0, 50, 128, 16, 48.0, true, false, 2000L, 300L, Set.of("say"), 1500L
        );
        CoreMcpTools.register(registry, bridge, config, new BlueprintStore());

        try (EmbeddedMcpServer server = new EmbeddedMcpServer(config, registry, bridge, new SseEventHub(4));
             HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            server.start();
            URI base = URI.create("http://127.0.0.1:" + server.boundPort());
            HttpResponse<String> init = postJsonRpc(client, base, null, """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"survival-test","version":"1.0"}}}
                """);
            String sessionId = init.headers().firstValue("Mcp-Session-Id").orElseThrow();

            JsonObject equipDefault = callToolOk(client, base, sessionId, 10, "equip_item",
                "{\"item_id\":\"minecraft:iron_sword\"}");
            assertTrue(equipDefault.get("equipped").getAsBoolean());
            assertEquals("minecraft:iron_sword", bridge.lastEquipItemId.get());
            assertEquals("main", bridge.lastEquipHand.get());

            JsonObject equipOffhand = callToolOk(client, base, sessionId, 11, "equip_item",
                "{\"item_id\":\"minecraft:shield\",\"hand\":\"offhand\"}");
            assertTrue(equipOffhand.get("equipped").getAsBoolean());
            assertEquals("minecraft:shield", bridge.lastEquipItemId.get());
            assertEquals("offhand", bridge.lastEquipHand.get());

            JsonObject armorAuto = callToolOk(client, base, sessionId, 12, "equip_armor", "{}");
            assertTrue(armorAuto.get("equipped").getAsBoolean());
            assertTrue(bridge.lastArmorAutoBest.get());
            assertEquals(null, bridge.lastArmorItemId.get());

            JsonObject armorSpecific = callToolOk(client, base, sessionId, 13, "equip_armor",
                "{\"auto_best\":false,\"item_id\":\"minecraft:iron_chestplate\"}");
            assertTrue(armorSpecific.get("equipped").getAsBoolean());
            assertFalse(bridge.lastArmorAutoBest.get());
            assertEquals("minecraft:iron_chestplate", bridge.lastArmorItemId.get());

            JsonObject dropDefault = callToolOk(client, base, sessionId, 14, "drop_item",
                "{\"item_id\":\"minecraft:cobblestone\"}");
            assertTrue(dropDefault.get("dropped").getAsBoolean());
            assertEquals("minecraft:cobblestone", bridge.lastDropItemId.get());
            assertEquals(1, bridge.lastDropCount.get());
            assertEquals(null, bridge.lastDropTowardPlayer.get());

            JsonObject dropExplicit = callToolOk(client, base, sessionId, 15, "drop_item",
                "{\"item_id\":\"minecraft:oak_planks\",\"count\":16,\"toward_player\":\"Alex\"}");
            assertTrue(dropExplicit.get("dropped").getAsBoolean());
            assertEquals("minecraft:oak_planks", bridge.lastDropItemId.get());
            assertEquals(16, bridge.lastDropCount.get());
            assertEquals("Alex", bridge.lastDropTowardPlayer.get());

            JsonObject chestTake = callToolOk(client, base, sessionId, 16, "chest_transfer",
                "{\"pos\":{\"x\":4,\"y\":64,\"z\":-2},\"action\":\"take\",\"item_id\":\"minecraft:iron_ingot\",\"count\":8}");
            assertTrue(chestTake.get("transferred").getAsBoolean());
            assertEquals(new BlockPos3i(4, 64, -2), bridge.lastChestPos.get());
            assertEquals("take", bridge.lastChestAction.get());
            assertEquals("minecraft:iron_ingot", bridge.lastChestItemId.get());
            assertEquals(8, bridge.lastChestCount.get());

            JsonObject chestStore = callToolOk(client, base, sessionId, 17, "chest_transfer",
                "{\"pos\":{\"x\":5,\"y\":65,\"z\":-3},\"action\":\"store\",\"item_id\":\"minecraft:dirt\",\"count\":64}");
            assertTrue(chestStore.get("transferred").getAsBoolean());
            assertEquals(new BlockPos3i(5, 65, -3), bridge.lastChestPos.get());
            assertEquals("store", bridge.lastChestAction.get());
            assertEquals("minecraft:dirt", bridge.lastChestItemId.get());
            assertEquals(64, bridge.lastChestCount.get());

            JsonObject craftDefault = callToolOk(client, base, sessionId, 18, "craft_item",
                "{\"item_id\":\"minecraft:oak_planks\"}");
            assertTrue(craftDefault.get("crafted").getAsBoolean());
            assertEquals("minecraft:oak_planks", bridge.lastCraftItemId.get());
            assertEquals(1, bridge.lastCraftCount.get());
            assertTrue(bridge.lastCraftUseNearbyTable.get());

            JsonObject craftExplicit = callToolOk(client, base, sessionId, 19, "craft_item",
                "{\"item_id\":\"minecraft:stick\",\"count\":4,\"use_nearby_table\":false}");
            assertTrue(craftExplicit.get("crafted").getAsBoolean());
            assertEquals("minecraft:stick", bridge.lastCraftItemId.get());
            assertEquals(4, bridge.lastCraftCount.get());
            assertFalse(bridge.lastCraftUseNearbyTable.get());

            bridge.nextEquipItemResult.set(ToolResult.failure("Item not found in inventory", "ITEM_NOT_FOUND"));
            JsonObject equipMissing = callToolRaw(client, base, sessionId, 20, "equip_item",
                "{\"item_id\":\"minecraft:netherite_sword\"}");
            assertTrue(equipMissing.get("isError").getAsBoolean());
            assertTrue(equipMissing.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("ITEM_NOT_FOUND"));

            bridge.nextCraftResult.set(ToolResult.failure("Crafting table required", "CRAFTING_TABLE_REQUIRED"));
            JsonObject craftNoTable = callToolRaw(client, base, sessionId, 21, "craft_item",
                "{\"item_id\":\"minecraft:iron_pickaxe\",\"use_nearby_table\":false}");
            assertTrue(craftNoTable.get("isError").getAsBoolean());
            assertTrue(craftNoTable.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("CRAFTING_TABLE_REQUIRED"));

            bridge.nextCraftResult.set(ToolResult.failure("Missing planks", "MISSING_INGREDIENTS"));
            JsonObject craftMissing = callToolRaw(client, base, sessionId, 22, "craft_item",
                "{\"item_id\":\"minecraft:chest\",\"count\":2}");
            assertTrue(craftMissing.get("isError").getAsBoolean());
            assertTrue(craftMissing.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("MISSING_INGREDIENTS"));

            int equipCallsBefore = bridge.equipItemCalls.get();
            int armorCallsBefore = bridge.equipArmorCalls.get();
            int dropCallsBefore = bridge.dropItemCalls.get();
            int chestCallsBefore = bridge.chestTransferCalls.get();
            int craftCallsBefore = bridge.craftItemCalls.get();

            for (String[] invalid : new String[][]{
                {"equip_item", "{\"item_id\":\"minecraft:iron_sword\",\"hand\":\"foot\"}"},
                {"equip_item", "{\"item_id\":\"  \"}"},
                {"equip_armor", "{\"auto_best\":false}"},
                {"equip_armor", "{\"auto_best\":false,\"item_id\":\"\"}"},
                {"drop_item", "{\"item_id\":\"minecraft:dirt\",\"count\":0}"},
                {"drop_item", "{\"item_id\":\"minecraft:dirt\",\"count\":2305}"},
                {"chest_transfer", "{\"pos\":{\"x\":0,\"y\":64,\"z\":0},\"action\":\"burn\",\"item_id\":\"minecraft:coal\",\"count\":1}"},
                {"chest_transfer", "{\"pos\":{\"x\":0,\"y\":64,\"z\":0},\"action\":\"take\",\"item_id\":\"minecraft:coal\",\"count\":0}"},
                {"chest_transfer", "{\"action\":\"take\",\"item_id\":\"minecraft:coal\",\"count\":1}"},
                {"chest_transfer", "{\"pos\":{\"x\":0,\"y\":64,\"z\":0},\"action\":\"take\",\"item_id\":\"minecraft:coal\"}"},
                {"craft_item", "{\"item_id\":\"minecraft:stick\",\"count\":0}"},
                {"craft_item", "{\"item_id\":\"minecraft:stick\",\"count\":257}"}
            }) {
                JsonObject bad = callToolRaw(client, base, sessionId, 30, invalid[0], invalid[1]);
                assertTrue(bad.get("isError").getAsBoolean(), () -> "Expected error for " + invalid[0] + " " + invalid[1]);
                assertTrue(bad.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("INVALID_ARGS"),
                    () -> "Expected INVALID_ARGS for " + invalid[0] + " " + invalid[1] + " got " + bad);
            }

            assertEquals(equipCallsBefore, bridge.equipItemCalls.get());
            assertEquals(armorCallsBefore, bridge.equipArmorCalls.get());
            assertEquals(dropCallsBefore, bridge.dropItemCalls.get());
            assertEquals(chestCallsBefore, bridge.chestTransferCalls.get());
            assertEquals(craftCallsBefore, bridge.craftItemCalls.get());

            bridge.worldReady.set(false);
            for (String[] tool : new String[][]{
                {"equip_item", "{\"item_id\":\"minecraft:iron_sword\"}"},
                {"equip_armor", "{}"},
                {"drop_item", "{\"item_id\":\"minecraft:dirt\"}"},
                {"chest_transfer", "{\"pos\":{\"x\":0,\"y\":64,\"z\":0},\"action\":\"take\",\"item_id\":\"minecraft:dirt\",\"count\":1}"},
                {"craft_item", "{\"item_id\":\"minecraft:stick\"}"}
            }) {
                JsonObject notReady = callToolRaw(client, base, sessionId, 40, tool[0], tool[1]);
                assertTrue(notReady.get("isError").getAsBoolean());
                assertTrue(notReady.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("WORLD_NOT_READY"));
            }
            bridge.worldReady.set(true);
        }
    }

    private static boolean enumContains(JsonArray arr, String expected) {
        for (JsonElement el : arr) {
            if (expected.equals(el.getAsString())) {
                return true;
            }
        }
        return false;
    }

    private static List<String> readSseFrame(BufferedReader reader) throws Exception {
        List<String> lines = new ArrayList<>();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                if (!lines.isEmpty()) {
                    return lines;
                }
                continue;
            }
            lines.add(line);
        }
        return lines;
    }

    private static HttpResponse<String> postJsonRpc(HttpClient client, URI base, String sessionId, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(base.resolve("/mcp"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (sessionId != null) {
            builder.header("Mcp-Session-Id", sessionId);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonObject callToolRaw(
        HttpClient client,
        URI base,
        String sessionId,
        int id,
        String name,
        String argsJson
    ) throws Exception {
        String payload = "{\"jsonrpc\":\"2.0\",\"id\":" + id
            + ",\"method\":\"tools/call\",\"params\":{\"name\":\"" + name
            + "\",\"arguments\":" + argsJson + "}}";
        HttpResponse<String> resp = postJsonRpc(client, base, sessionId, payload);
        assertEquals(200, resp.statusCode());
        JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
        assertNotNull(root.getAsJsonObject("result"));
        return root.getAsJsonObject("result");
    }

    private static JsonObject callToolOk(
        HttpClient client,
        URI base,
        String sessionId,
        int id,
        String name,
        String argsJson
    ) throws Exception {
        JsonObject result = callToolRaw(client, base, sessionId, id, name, argsJson);
        assertFalse(result.get("isError").getAsBoolean(), () -> "Tool " + name + " failed: " + result);
        return result.getAsJsonObject("structuredContent");
    }

    private static final class FakeWorldBridge implements Mine3DWorldBridge {
        final Path schematicsDir;
        final AtomicBoolean worldReady = new AtomicBoolean(true);
        final SpatialMemoryStore store = new SpatialMemoryStore();
        final EphemeralEventBuffer buffer = new EphemeralEventBuffer(16);
        final List<String> sentMessages = new CopyOnWriteArrayList<>();
        final AtomicReference<LidarRequest> lastLidarRequest = new AtomicReference<>();
        final AtomicReference<Goal> lastGoal = new AtomicReference<>();
        final AtomicInteger stopActionCalls = new AtomicInteger();
        final AtomicInteger equipItemCalls = new AtomicInteger();
        final AtomicInteger equipArmorCalls = new AtomicInteger();
        final AtomicInteger dropItemCalls = new AtomicInteger();
        final AtomicInteger chestTransferCalls = new AtomicInteger();
        final AtomicInteger craftItemCalls = new AtomicInteger();
        final AtomicReference<String> lastEquipItemId = new AtomicReference<>();
        final AtomicReference<String> lastEquipHand = new AtomicReference<>();
        final AtomicReference<Boolean> lastArmorAutoBest = new AtomicReference<>();
        final AtomicReference<String> lastArmorItemId = new AtomicReference<>();
        final AtomicReference<String> lastDropItemId = new AtomicReference<>();
        final AtomicReference<Integer> lastDropCount = new AtomicReference<>();
        final AtomicReference<String> lastDropTowardPlayer = new AtomicReference<>();
        final AtomicReference<BlockPos3i> lastChestPos = new AtomicReference<>();
        final AtomicReference<String> lastChestAction = new AtomicReference<>();
        final AtomicReference<String> lastChestItemId = new AtomicReference<>();
        final AtomicReference<Integer> lastChestCount = new AtomicReference<>();
        final AtomicReference<String> lastCraftItemId = new AtomicReference<>();
        final AtomicReference<Integer> lastCraftCount = new AtomicReference<>();
        final AtomicReference<Boolean> lastCraftUseNearbyTable = new AtomicReference<>();
        final AtomicReference<ToolResult> nextEquipItemResult = new AtomicReference<>(
            ToolResult.success("Equipped item", "{\"equipped\":true}")
        );
        final AtomicReference<ToolResult> nextEquipArmorResult = new AtomicReference<>(
            ToolResult.success("Equipped armor", "{\"equipped\":true}")
        );
        final AtomicReference<ToolResult> nextDropItemResult = new AtomicReference<>(
            ToolResult.success("Dropped item", "{\"dropped\":true}")
        );
        final AtomicReference<ToolResult> nextChestTransferResult = new AtomicReference<>(
            ToolResult.success("Transferred item", "{\"transferred\":true}")
        );
        final AtomicReference<ToolResult> nextCraftResult = new AtomicReference<>(
            ToolResult.success("Crafted item", "{\"crafted\":true}")
        );
        final AtomicInteger executeCalls = new AtomicInteger();
        final AtomicInteger survivalExecuteCalls = new AtomicInteger();
        final AtomicInteger resumeCalls = new AtomicInteger();
        final AtomicInteger undoCalls = new AtomicInteger();
        final AtomicReference<Blueprint> lastExecutedBlueprint = new AtomicReference<>();
        final AtomicReference<BlockPos3i> lastExecutedAnchor = new AtomicReference<>();
        final AtomicReference<Blueprint> lastSurvivalBlueprint = new AtomicReference<>();
        final AtomicReference<BlockPos3i> lastSurvivalAnchor = new AtomicReference<>();
        final AtomicReference<ToolResult> nextResumeResult = new AtomicReference<>(
            ToolResult.failure("No saved survival build", "NO_SAVED_BUILD")
        );
        final AtomicReference<BodyStatusSnapshot> currentBodyStatus = new AtomicReference<>(
            new BodyStatusSnapshot("IDLE", "none", null, 0, 0, null, null, 0L)
        );
        final AtomicReference<BuildProgressSnapshot> currentBuildProgress = new AtomicReference<>(
            BuildProgressSnapshot.idle()
        );

        FakeWorldBridge(Path schematicsDir) {
            this.schematicsDir = schematicsDir;
            int[] heights = new int[SpatialCell.HEIGHTMAP_LENGTH];
            Arrays.fill(heights, 64);
            CellKey key = new CellKey(OVERWORLD, 0, 4, 0);
            store.observe(new SpatialCell(
                key,
                heights,
                List.of(new SurfaceColumn(4, 4, List.of(new ExposedVoxel(64, "minecraft:grass_block", true, false, false)))),
                Set.of(new FeatureTag("flat_clearing")),
                Map.of(),
                Map.of(),
                Map.of(),
                10L,
                "player"
            ));
        }

        @Override
        public boolean isWorldReady() {
            return worldReady.get();
        }

        @Override
        public Optional<WorldId> currentWorldId() {
            return worldReady.get() ? Optional.of(new WorldId("local:test-world")) : Optional.empty();
        }

        @Override
        public Optional<EgoView> currentEgoView() {
            if (!worldReady.get()) {
                return Optional.empty();
            }
            InnerShell inner = new InnerShell(List.of(
                new InnerShell.InnerCell(new BlockPos3i(2, 64, 3), "minecraft:grass_block", true, true, 0, 4, false, null, null)
            ));
            return Optional.of(store.buildEgoView(new BlockPos3i(2, 64, 3), Facing.EAST, OVERWORLD, inner, List.of(), 100L));
        }

        @Override
        public Optional<PlayerStatusSnapshot> currentStatus() {
            if (!worldReady.get()) {
                return Optional.empty();
            }
            return Optional.of(new PlayerStatusSnapshot(
                OVERWORLD,
                new BlockPos3i(2, 64, 3),
                -90f,
                0f,
                Facing.EAST,
                18.0,
                20.0,
                19,
                5.0f,
                300,
                300,
                false,
                "survival",
                0,
                List.of(new InventorySlot(0, "minecraft:oak_planks", 16)),
                100L,
                "local:test-world"
            ));
        }

        @Override
        public SpatialMemoryStore spatialStore() {
            return store;
        }

        @Override
        public EphemeralEventBuffer eventBuffer() {
            return buffer;
        }

        @Override
        public CompletableFuture<LidarResult> lidarScan(LidarRequest request) {
            lastLidarRequest.set(request);
            List<LidarHit> hits = request.rays().stream()
                .map(ray -> new LidarHit(
                    ray.relYawDegrees(),
                    ray.relPitchDegrees(),
                    true,
                    12.5,
                    "minecraft:stone",
                    new BlockPos3i(14, 65, 3),
                    "west"
                ))
                .toList();
            return CompletableFuture.completedFuture(new LidarResult(new BlockPos3i(2, 64, 3), -90f, 0f, hits, 100L));
        }

        @Override
        public CompletableFuture<Void> sendChat(String sanitizedMessage) {
            sentMessages.add(sanitizedMessage);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public ToolResult submitGoal(Goal goal) {
            lastGoal.set(goal);
            return ToolResult.success("Goal accepted", "{\"accepted\":true}");
        }

        @Override
        public ToolResult stopAction() {
            stopActionCalls.incrementAndGet();
            currentBodyStatus.set(new BodyStatusSnapshot("IDLE", "none", null, 0, 0, null, null, 0L));
            return ToolResult.success("Action stopped", "{\"stopped\":true}");
        }

        @Override
        public ToolResult equipItem(String itemId, String hand) {
            equipItemCalls.incrementAndGet();
            lastEquipItemId.set(itemId);
            lastEquipHand.set(hand);
            return nextEquipItemResult.get();
        }

        @Override
        public ToolResult equipArmor(boolean autoBest, String itemId) {
            equipArmorCalls.incrementAndGet();
            lastArmorAutoBest.set(autoBest);
            lastArmorItemId.set(itemId);
            return nextEquipArmorResult.get();
        }

        @Override
        public ToolResult dropItem(String itemId, int count, String towardPlayer) {
            dropItemCalls.incrementAndGet();
            lastDropItemId.set(itemId);
            lastDropCount.set(count);
            lastDropTowardPlayer.set(towardPlayer);
            return nextDropItemResult.get();
        }

        @Override
        public ToolResult chestTransfer(BlockPos3i pos, String action, String itemId, int count) {
            chestTransferCalls.incrementAndGet();
            lastChestPos.set(pos);
            lastChestAction.set(action);
            lastChestItemId.set(itemId);
            lastChestCount.set(count);
            return nextChestTransferResult.get();
        }

        @Override
        public ToolResult craftItem(String itemId, int count, boolean useNearbyTable) {
            craftItemCalls.incrementAndGet();
            lastCraftItemId.set(itemId);
            lastCraftCount.set(count);
            lastCraftUseNearbyTable.set(useNearbyTable);
            return nextCraftResult.get();
        }

        @Override
        public BodyStatusSnapshot bodyStatus() {
            return currentBodyStatus.get();
        }

        @Override
        public ToolResult executeCreativeBlueprint(Blueprint blueprint, BlockPos3i anchor) {
            int n = executeCalls.incrementAndGet();
            lastExecutedBlueprint.set(blueprint);
            lastExecutedAnchor.set(anchor);
            return ToolResult.success("Executed blueprint", "{\"jobId\":\"job-" + n + "\",\"accepted\":true}");
        }

        @Override
        public ToolResult executeSurvivalBlueprint(Blueprint blueprint, BlockPos3i anchor) {
            int n = survivalExecuteCalls.incrementAndGet();
            lastSurvivalBlueprint.set(blueprint);
            lastSurvivalAnchor.set(anchor);
            return ToolResult.success("Queued survival blueprint", "{\"jobId\":\"sjob-" + n + "\",\"accepted\":true}");
        }

        @Override
        public ToolResult resumeSurvivalBuild() {
            resumeCalls.incrementAndGet();
            return nextResumeResult.get();
        }

        @Override
        public ToolResult undoLastCreativeBuild() {
            undoCalls.incrementAndGet();
            return ToolResult.success("Undid last build", "{\"undone\":true}");
        }

        @Override
        public BuildProgressSnapshot buildProgress() {
            return currentBuildProgress.get();
        }

        @Override
        public Path schematicsDirectory() {
            return schematicsDir;
        }
    }
}
