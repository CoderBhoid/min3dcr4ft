package dev.mine3d.spatial;

import com.google.gson.Gson;
import dev.mine3d.spatial.json.SpatialJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpatialMemoryCodecTest {
    private static final DimensionId OVERWORLD = new DimensionId("minecraft:overworld");

    private static SpatialWorldSnapshot sampleSnapshot() {
        int[] heights = new int[SpatialCell.HEIGHTMAP_LENGTH];
        Arrays.fill(heights, SpatialCell.EMPTY_TOP_Y);
        heights[3 * 16 + 2] = 64;

        BlockPos3i chestPos = new BlockPos3i(2, 64, 3);
        BlockPos3i lavaPos = new BlockPos3i(4, 63, 5);
        CellKey key = CellKey.fromBlockPos(OVERWORLD, chestPos);
        SpatialCell cell = new SpatialCell(
            key,
            heights,
            List.of(new SurfaceColumn(2, 3, List.of(new ExposedVoxel(64, "minecraft:chest", true, false, false)))),
            Set.of(new FeatureTag("base")),
            Map.of(chestPos, new InteractableRecord(chestPos, InteractableKind.CHEST, "minecraft:chest", Map.of("minecraft:bread", 3), 100L)),
            Map.of(lavaPos, new HazardMarker(lavaPos, HazardKind.LAVA, 4, 100L)),
            Map.of("e1", new EntitySighting("e1", "minecraft:villager", new BlockPos3i(1, 64, 2), 99L, 50L)),
            100L,
            "agent-1"
        );
        Landmark landmark = new Landmark("spawn_hut", OVERWORLD, new BlockPos3i(2, 64, 3), "Shelter");
        return new SpatialWorldSnapshot(List.of(cell), List.of(landmark));
    }

    @Test
    void rawJsonUsesExplicitPosKeysTypeDiscriminatorsAndNeverContainsSeed() {
        Gson gson = SpatialJson.createGson();
        SpatialWorldSnapshot snapshot = sampleSnapshot();
        String snapshotJson = gson.toJson(snapshot, SpatialWorldSnapshot.class);

        assertTrue(snapshotJson.contains("\"2,64,3\""));
        assertTrue(snapshotJson.contains("\"4,63,5\""));
        assertFalse(snapshotJson.toLowerCase().contains("seed"));
        assertEquals(snapshot, gson.fromJson(snapshotJson, SpatialWorldSnapshot.class));

        CellKey key = new CellKey(OVERWORLD, 0, 4, 0);
        BlockPos3i pos = new BlockPos3i(3, 64, 5);
        HazardMarker marker = new HazardMarker(pos, HazardKind.MAGMA, 3, 20L);
        List<SalienceAlert> alerts = List.of(
            new SalienceAlert.CellFirstObserved(key, 10L),
            new SalienceAlert.HazardAppeared(key, marker, 20L),
            new SalienceAlert.InteractableChanged(key, pos, InteractableKind.BARREL, SalienceAlert.ChangeKind.MOVED, 30L),
            new SalienceAlert.BlueprintBlockModified(key, pos, "minecraft:oak_planks", "minecraft:air", 40L),
            new SalienceAlert.PlannedSiteCleared(key, "orchard", 7, 50L)
        );
        for (SalienceAlert alert : alerts) {
            String json = gson.toJson(alert, SalienceAlert.class);
            assertTrue(json.contains("\"type\":\""));
            assertEquals(alert, gson.fromJson(json, SalienceAlert.class));
        }

        List<WorldEvent> events = List.of(
            new WorldEvent.AudioPing("minecraft:entity.creeper.primed", "behind", 4.5, 60L),
            new WorldEvent.DamageTaken("fall", 3.0f, 61L),
            new WorldEvent.ChatMessage("alex", "watch out", 62L, false),
            new WorldEvent.ChatMessage("mine3d", "on my way", 63L, true),
            new WorldEvent.ReflexInterrupt("lava_ahead", pos, true, 64L),
            new WorldEvent.SalienceEvent(alerts.get(1)),
            new WorldEvent.GoalCompleted("travel_to", "Arrived at camp", pos, 65L),
            new WorldEvent.BuildCompleted("survival", "job-1", "cabin-1", 95, 98, 3, false, pos, 66L)
        );
        for (WorldEvent event : events) {
            String json = gson.toJson(event, WorldEvent.class);
            assertTrue(json.contains("\"type\":\""));
            assertEquals(event, gson.fromJson(json, WorldEvent.class));
        }

        String legacyChatJson = "{\"type\":\"chat_message\",\"sender\":\"steve\",\"text\":\"hi\",\"tick\":70}";
        assertEquals(
            new WorldEvent.ChatMessage("steve", "hi", 70L, false),
            gson.fromJson(legacyChatJson, WorldEvent.class)
        );
        String goalJson = gson.toJson(
            new WorldEvent.GoalCompleted("travel_to", "Arrived at camp", pos, 65L),
            WorldEvent.class
        );
        assertTrue(goalJson.contains("\"type\":\"goal_completed\""));
        assertTrue(goalJson.contains("\"finalPos\":\"3,64,5\""));
        String buildJson = gson.toJson(
            new WorldEvent.BuildCompleted("creative", "job-2", "tower-1", 40, 40, 0, true, pos, 67L),
            WorldEvent.class
        );
        assertTrue(buildJson.contains("\"type\":\"build_completed\""));
        assertTrue(buildJson.contains("\"anchor\":\"3,64,5\""));
    }

    @Test
    void codecRoundTripsByWorldIdAndDoesNotClobberOnPartialWrite(@TempDir Path tempDir) throws IOException {
        SpatialMemoryCodec codec = new SpatialMemoryCodec(tempDir);
        WorldId worldA = new WorldId("play.example.com:25565");
        WorldId worldB = new WorldId("play_example_com_25565");
        SpatialWorldSnapshot snapshot = sampleSnapshot();

        assertEquals(Optional.empty(), codec.load(worldA));
        assertTrue(codec.filePathFor(worldA).getFileName().toString().equals(worldA.storageKey() + ".spatial.json.gz"));
        assertFalse(codec.filePathFor(worldA).equals(codec.filePathFor(worldB)));

        codec.save(worldA, snapshot);
        assertEquals(Optional.of(snapshot), codec.load(worldA));
        assertEquals(Optional.empty(), codec.load(worldB));

        assertThrows(IOException.class, () -> codec.saveStream(worldA, out -> {
            out.write("partial-corrupt-data".getBytes(StandardCharsets.UTF_8));
            throw new IOException("simulated disk failure");
        }));

        assertEquals(Optional.of(snapshot), codec.load(worldA));
        try (Stream<Path> files = Files.list(tempDir)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")));
        }
    }
}
