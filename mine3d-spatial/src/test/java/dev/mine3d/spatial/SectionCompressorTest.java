package dev.mine3d.spatial;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SectionCompressorTest {
    private static final DimensionId OVERWORLD = new DimensionId("minecraft:overworld");
    private static final SectionBlock AIR = new SectionBlock("minecraft:air", false, false, false, false);
    private static final SectionBlock STONE = new SectionBlock("minecraft:stone", true, false, false, true);
    private static final SectionBlock WATER = new SectionBlock("minecraft:water", false, true, false, false);
    private static final SectionBlock LAVA = new SectionBlock("minecraft:lava", false, true, true, false);
    private static final SectionBlock GLASS = new SectionBlock("minecraft:glass", true, false, false, false);
    private static final SectionBlock CHEST = new SectionBlock("minecraft:chest", true, false, false, false);

    private static Set<BlockPos3i> voxelPositions(SpatialCell cell) {
        int baseX = cell.key().cx() * 16;
        int baseZ = cell.key().cz() * 16;
        Set<BlockPos3i> result = new HashSet<>();
        for (SurfaceColumn col : cell.surfaceColumns()) {
            for (ExposedVoxel voxel : col.voxels()) {
                result.add(new BlockPos3i(baseX + col.localX(), voxel.y(), baseZ + col.localZ()));
            }
        }
        return result;
    }

    @Test
    void discardsBuriedOpaqueInteriorAndAirWhileKeepingExposedShell() {
        CellKey key = new CellKey(OVERWORLD, 1, 4, 2);
        VoxelReader reader = (x, y, z) -> {
            if (x >= 2 && x <= 6 && y >= 2 && y <= 6 && z >= 2 && z <= 6) {
                return STONE;
            }
            return AIR;
        };

        SpatialCell cell = SectionCompressor.compress(key, reader, 100L, "agent-1");
        Set<BlockPos3i> positions = voxelPositions(cell);

        int baseX = key.cx() * 16;
        int baseY = key.cy() * 16;
        int baseZ = key.cz() * 16;

        assertFalse(positions.contains(new BlockPos3i(baseX + 4, baseY + 4, baseZ + 4)));
        assertFalse(positions.contains(new BlockPos3i(baseX + 0, baseY + 0, baseZ + 0)));
        assertTrue(positions.contains(new BlockPos3i(baseX + 2, baseY + 4, baseZ + 4)));
        assertTrue(positions.contains(new BlockPos3i(baseX + 6, baseY + 4, baseZ + 4)));
        assertTrue(positions.contains(new BlockPos3i(baseX + 4, baseY + 6, baseZ + 4)));
        assertTrue(positions.contains(new BlockPos3i(baseX + 4, baseY + 2, baseZ + 4)));

        assertEquals(baseY + 6, cell.topYAt(4, 4));
        assertEquals(SpatialCell.EMPTY_TOP_Y, cell.topYAt(0, 0));
    }

    @Test
    void preservesOverhangsCaveCeilingsFloorsFluidsHazardsAndNonOpaqueInteractables() {
        CellKey key = new CellKey(OVERWORLD, 0, 1, 0);
        BlockPos3i chestPos = new BlockPos3i(5, 22, 5);
        Map<BlockPos3i, InteractableRecord> interactables = Map.of(
            chestPos,
            new InteractableRecord(chestPos, InteractableKind.CHEST, "minecraft:chest", Map.of("minecraft:coal", 4), 50L)
        );
        BlockPos3i lavaPos = new BlockPos3i(6, 20, 5);
        Map<BlockPos3i, HazardMarker> hazards = Map.of(
            lavaPos,
            new HazardMarker(lavaPos, HazardKind.LAVA, 4, 50L)
        );

        VoxelReader reader = (x, y, z) -> {
            if (y <= 4) {
                return STONE;
            }
            if (y >= 8) {
                return STONE;
            }
            if (x == 5 && y == 6 && z == 5) {
                return CHEST;
            }
            if (x == 6 && y == 4 && z == 5) {
                return LAVA;
            }
            if (x == 7 && y == 5 && z == 5) {
                return LAVA;
            }
            if (x == 8 && y == 5 && z == 5) {
                return WATER;
            }
            if (x == 9 && y == 5 && z == 5) {
                return GLASS;
            }
            return AIR;
        };

        SpatialCell cell = SectionCompressor.compress(
            key, reader, null, Set.of(new FeatureTag("cave")),
            interactables, hazards, Map.of(), 50L, "agent-1"
        );
        Set<BlockPos3i> positions = voxelPositions(cell);

        assertFalse(positions.contains(new BlockPos3i(3, 18, 3)));
        assertFalse(positions.contains(new BlockPos3i(3, 28, 3)));
        assertTrue(positions.contains(new BlockPos3i(3, 20, 3)));
        assertTrue(positions.contains(new BlockPos3i(3, 24, 3)));
        assertTrue(positions.contains(chestPos));
        assertTrue(positions.contains(new BlockPos3i(7, 21, 5)));
        assertTrue(positions.contains(new BlockPos3i(8, 21, 5)));
        assertTrue(positions.contains(new BlockPos3i(9, 21, 5)));
        assertEquals(31, cell.topYAt(3, 3));
        assertTrue(cell.features().contains(new FeatureTag("cave")));
    }

    @Test
    void neighborBorderReaderAllowsDiscardingBuriedBoundaryBlocks() {
        CellKey key = new CellKey(OVERWORLD, 0, 2, 0);
        VoxelReader reader = (x, y, z) -> STONE;

        SpatialCell withoutNeighbor = SectionCompressor.compress(key, reader, null, Set.of(), Map.of(), Map.of(), Map.of(), 10L, "a");
        assertTrue(voxelPositions(withoutNeighbor).contains(new BlockPos3i(0, 32 + 5, 5)));

        SpatialCell withSolidNeighbor = SectionCompressor.compress(key, reader, (x, y, z) -> STONE, Set.of(), Map.of(), Map.of(), Map.of(), 10L, "a");
        assertTrue(withSolidNeighbor.surfaceColumns().isEmpty());
    }

    @Test
    void autoTagsLavaPoolWaterBodyAndFlatClearing() {
        CellKey lavaKey = new CellKey(OVERWORLD, 0, 0, 0);
        VoxelReader lavaReader = (x, y, z) -> {
            if (y == 0) {
                return STONE;
            }
            if (y == 1 && z == 0 && x < 3) {
                return LAVA;
            }
            if (y == 1 && z == 1 && x < 10) {
                return WATER;
            }
            return AIR;
        };

        SpatialCell cell = SectionCompressor.compress(
            lavaKey, lavaReader, null, Set.of(new FeatureTag("origin")),
            new HashMap<>(), new HashMap<>(), new HashMap<>(), 20L, "agent-1"
        );

        assertTrue(cell.features().contains(new FeatureTag("lava_pool")));
        assertTrue(cell.features().contains(new FeatureTag("water_body")));
        assertTrue(cell.features().contains(new FeatureTag("flat_clearing")));
        assertTrue(cell.features().contains(new FeatureTag("origin")));
    }
}
