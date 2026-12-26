package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.InteractableKind;
import dev.mine3d.spatial.InteractableRecord;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MaterialManifestTest {
    @Test
    void countsNormalizeWallVariantsOmitAirAndCountMultiPartBlocksOnce() {
        Map<BlockPos3i, BlockStateSpec> blocks = new LinkedHashMap<>();
        blocks.put(new BlockPos3i(0, 0, 0), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(1, 0, 0), BlockStateSpec.of("minecraft:air"));
        blocks.put(new BlockPos3i(2, 0, 0), BlockStateSpec.of("minecraft:water"));
        blocks.put(new BlockPos3i(3, 0, 0), BlockStateSpec.of("minecraft:lava"));
        blocks.put(new BlockPos3i(0, 1, 0), BlockStateSpec.of("minecraft:torch"));
        blocks.put(new BlockPos3i(1, 1, 0), BlockStateSpec.of("minecraft:wall_torch", Map.of("facing", "north")));
        blocks.put(new BlockPos3i(2, 1, 0), BlockStateSpec.of("minecraft:oak_door", Map.of("half", "lower", "facing", "north")));
        blocks.put(new BlockPos3i(2, 2, 0), BlockStateSpec.of("minecraft:oak_door", Map.of("half", "upper", "facing", "north")));
        blocks.put(new BlockPos3i(3, 1, 0), BlockStateSpec.of("minecraft:red_bed", Map.of("part", "foot", "facing", "north")));
        blocks.put(new BlockPos3i(3, 1, -1), BlockStateSpec.of("minecraft:red_bed", Map.of("part", "head", "facing", "north")));
        blocks.put(new BlockPos3i(4, 1, 0), BlockStateSpec.of("minecraft:tall_grass", Map.of("half", "lower")));
        blocks.put(new BlockPos3i(4, 2, 0), BlockStateSpec.of("minecraft:tall_grass", Map.of("half", "upper")));

        Blueprint bp = new Blueprint(
            "manifest-test",
            "Manifest Test",
            BoundingBox3i.fromPositions(blocks.keySet()),
            blocks,
            List.of()
        );

        MaterialManifest manifest = MaterialManifest.fromBlueprint(bp);
        assertEquals(1, manifest.countOf("minecraft:stone"));
        assertEquals(2, manifest.countOf("minecraft:torch"));
        assertEquals(1, manifest.countOf("minecraft:oak_door"));
        assertEquals(1, manifest.countOf("minecraft:red_bed"));
        assertEquals(1, manifest.countOf("minecraft:tall_grass"));
        assertFalse(manifest.counts().containsKey("minecraft:air"));
        assertFalse(manifest.counts().containsKey("minecraft:water"));
        assertFalse(manifest.counts().containsKey("minecraft:lava"));
        assertFalse(manifest.counts().containsKey("minecraft:wall_torch"));
        assertEquals(6, manifest.totalBlocks());
    }

    @Test
    void computesDeficitsAgainstInventoryAndKnownContainers() {
        Blueprint bp = new Blueprint(
            "deficit-test",
            "Deficit Test",
            new BoundingBox3i(new BlockPos3i(0, 0, 0), new BlockPos3i(9, 0, 0)),
            Map.ofEntries(
                Map.entry(new BlockPos3i(0, 0, 0), BlockStateSpec.of("minecraft:stone")),
                Map.entry(new BlockPos3i(1, 0, 0), BlockStateSpec.of("minecraft:stone")),
                Map.entry(new BlockPos3i(2, 0, 0), BlockStateSpec.of("minecraft:stone")),
                Map.entry(new BlockPos3i(3, 0, 0), BlockStateSpec.of("minecraft:stone")),
                Map.entry(new BlockPos3i(4, 0, 0), BlockStateSpec.of("minecraft:oak_planks")),
                Map.entry(new BlockPos3i(5, 0, 0), BlockStateSpec.of("minecraft:oak_planks")),
                Map.entry(new BlockPos3i(6, 0, 0), BlockStateSpec.of("minecraft:oak_door", Map.of("half", "lower")))
            ),
            List.of()
        );

        MaterialManifest manifest = MaterialManifest.fromBlueprint(bp);
        List<InteractableRecord> containers = List.of(
            new InteractableRecord(
                new BlockPos3i(10, 64, 10),
                InteractableKind.CHEST,
                "minecraft:chest",
                Map.of("minecraft:stone", 2, "minecraft:oak_planks", 5),
                100L
            ),
            new InteractableRecord(
                new BlockPos3i(12, 64, 10),
                InteractableKind.BARREL,
                "minecraft:barrel",
                Map.of("minecraft:stone", 1),
                101L
            ),
            new InteractableRecord(
                new BlockPos3i(14, 64, 10),
                InteractableKind.CRAFTING_TABLE,
                "minecraft:crafting_table",
                Map.of(),
                102L
            )
        );

        MaterialManifest.DeficitReport report = manifest.computeDeficits(
            Map.of("minecraft:stone", 1),
            containers
        );

        assertEquals(Map.of("minecraft:stone", 1), report.availableInInventory());
        assertEquals(
            Map.of("minecraft:oak_planks", 5, "minecraft:stone", 3),
            report.availableInContainers()
        );
        assertEquals(Map.of("minecraft:oak_door", 1), report.missing());
    }
}
