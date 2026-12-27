package dev.mine3d.builder.survival;

import dev.mine3d.builder.BlockStateSpec;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.Face;
import dev.mine3d.builder.HouseMacro;
import dev.mine3d.builder.HouseSpec;
import dev.mine3d.builder.PlacementStep;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.WorldId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurvivalBuildStoreTest {
    @TempDir
    Path tempDir;

    @Test
    void savesLoadsAndClearsAtomicallyPerWorldWithKeyStringPositions() throws IOException {
        Path storeDir = tempDir.resolve("builds");
        SurvivalBuildStore store = new SurvivalBuildStore(storeDir);

        WorldId worldA = new WorldId("survival:alpha");
        WorldId worldB = new WorldId("survival:beta");
        DimensionId overworld = new DimensionId("minecraft:overworld");
        Blueprint house = HouseMacro.generate(new HouseSpec(7, 7, 4, 3, Map.of()));

        SurvivalBuildRecord recordA = new SurvivalBuildRecord(
            "job-alpha-1",
            house.id(),
            worldA,
            overworld,
            new BlockPos3i(100, 64, -20),
            house,
            12,
            Set.of(new BlockPos3i(101, 65, -19), new BlockPos3i(101, 66, -19)),
            1,
            Map.of(12, 2, 15, 1),
            SurvivalBuildPhase.PAUSED_MISSING_MATERIALS,
            "missing oak_planks",
            Map.of("minecraft:oak_planks", 16),
            4200L
        );

        assertEquals(Optional.empty(), store.load(worldA));
        store.save(recordA);

        Path expectedFile = storeDir.resolve(worldA.storageKey() + ".build.json.gz");
        assertTrue(Files.exists(expectedFile));
        assertEquals(Optional.empty(), store.load(worldB));

        String rawJson;
        try (GZIPInputStream gzip = new GZIPInputStream(Files.newInputStream(expectedFile))) {
            rawJson = new String(gzip.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(rawJson.contains("\"anchor\":\"100,64,-20\""));
        assertTrue(rawJson.contains("\"101,65,-19\""));
        assertTrue(rawJson.contains("\"0,0,0\""));

        Optional<SurvivalBuildRecord> loaded = store.load(worldA);
        assertTrue(loaded.isPresent());
        assertEquals(recordA, loaded.get());

        store.clear(worldA);
        assertFalse(Files.exists(expectedFile));
        assertEquals(Optional.empty(), store.load(worldA));
    }

    @Test
    void plannerTranslatesSkipsMatchingStepsEnforcesSafeTeardownAndRetryCap() {
        BlockPos3i offset = new BlockPos3i(10, 64, -5);
        BlockStateSpec stone = BlockStateSpec.of("minecraft:stone");
        BlockStateSpec stairNorth = BlockStateSpec.parseCanonical("minecraft:oak_stairs[facing=north,half=bottom]");
        BlockStateSpec stairSouth = BlockStateSpec.parseCanonical("minecraft:oak_stairs[facing=south,half=bottom]");
        BlockStateSpec doorLower = BlockStateSpec.parseCanonical("minecraft:oak_door[facing=north,half=lower]");
        BlockStateSpec doorUpper = BlockStateSpec.parseCanonical("minecraft:oak_door[facing=north,half=upper]");

        List<PlacementStep> rawSteps = List.of(
            new PlacementStep(new BlockPos3i(0, 0, 0), stone, new BlockPos3i(0, -1, 0), Face.UP, 0.5, 0f, 0f, false, List.of()),
            new PlacementStep(new BlockPos3i(1, 0, 0), stairNorth, new BlockPos3i(1, -1, 0), Face.UP, 0.5, 0f, 0f, false, List.of()),
            new PlacementStep(new BlockPos3i(2, 0, 0), doorLower, new BlockPos3i(2, -1, 0), Face.UP, 0.5, 0f, 0f, true, List.of(new BlockPos3i(2, 1, 0))),
            new PlacementStep(new BlockPos3i(3, 0, 0), stone, new BlockPos3i(3, -1, 0), Face.UP, 0.5, 0f, 0f, false, List.of())
        );

        List<PlacementStep> translated = SurvivalBuildPlanner.translateSteps(rawSteps, offset);
        assertEquals(new BlockPos3i(10, 64, -5), translated.get(0).target());
        assertEquals(new BlockPos3i(10, 63, -5), translated.get(0).supportPos());
        assertEquals(List.of(new BlockPos3i(12, 65, -5)), translated.get(2).reservedPositions());
        assertEquals(
            List.of(new BlockPos3i(10, 64, -5), new BlockPos3i(12, 65, -5)),
            SurvivalBuildPlanner.translatePositions(List.of(new BlockPos3i(0, 0, 0), new BlockPos3i(2, 1, 0)), offset)
        );

        Map<BlockPos3i, BlockStateSpec> liveWorld = new HashMap<>();
        liveWorld.put(new BlockPos3i(10, 64, -5), stone);
        liveWorld.put(new BlockPos3i(11, 64, -5), stairSouth);
        assertEquals(1, SurvivalBuildPlanner.nextPendingStepIndex(translated, 0, liveWorld::get));

        liveWorld.put(new BlockPos3i(11, 64, -5), stairNorth);
        liveWorld.put(new BlockPos3i(12, 64, -5), doorLower);
        // Upper half missing -> must NOT skip door step.
        assertEquals(2, SurvivalBuildPlanner.nextPendingStepIndex(translated, 0, liveWorld::get));

        liveWorld.put(new BlockPos3i(12, 65, -5), doorUpper);
        assertEquals(3, SurvivalBuildPlanner.nextPendingStepIndex(translated, 0, liveWorld::get));

        liveWorld.put(new BlockPos3i(13, 64, -5), stone);
        assertEquals(4, SurvivalBuildPlanner.nextPendingStepIndex(translated, 0, liveWorld::get));

        Set<BlockPos3i> scaffolds = Set.of(
            new BlockPos3i(10, 64, -5),
            new BlockPos3i(9, 64, -5),
            new BlockPos3i(9, 66, -5),
            new BlockPos3i(9, 65, -5)
        );
        Set<BlockPos3i> realBlueprint = Set.of(new BlockPos3i(10, 64, -5));
        assertEquals(
            List.of(
                new BlockPos3i(9, 66, -5),
                new BlockPos3i(9, 65, -5),
                new BlockPos3i(9, 64, -5)
            ),
            SurvivalBuildPlanner.safeTeardownOrder(scaffolds, realBlueprint)
        );

        Map<Integer, Integer> retries = Map.of(0, 0, 1, 2, 2, 3, 3, 4);
        assertTrue(SurvivalBuildPlanner.shouldRetry(retries, 0, 3));
        assertTrue(SurvivalBuildPlanner.shouldRetry(retries, 1, 3));
        assertTrue(SurvivalBuildPlanner.shouldRetry(retries, 99, 3));
        assertFalse(SurvivalBuildPlanner.shouldRetry(retries, 2, 3));
        assertFalse(SurvivalBuildPlanner.shouldRetry(retries, 3, 3));
    }
}
