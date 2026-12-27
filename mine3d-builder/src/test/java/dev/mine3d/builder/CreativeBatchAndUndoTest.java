package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CreativeBatchAndUndoTest {
    private static final DimensionId OVERWORLD = new DimensionId("minecraft:overworld");

    @Test
    void plannerTranslatesMinToAnchorOrdersTwoPassAndCollectsCells() {
        Map<BlockPos3i, BlockStateSpec> blocks = new LinkedHashMap<>();
        blocks.put(new BlockPos3i(10, 5, 10), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(26, 21, 26), BlockStateSpec.of("minecraft:oak_planks"));
        blocks.put(new BlockPos3i(10, 6, 10), BlockStateSpec.parseCanonical("minecraft:torch"));
        blocks.put(new BlockPos3i(11, 6, 10), BlockStateSpec.parseCanonical("minecraft:oak_stairs[facing=east,half=bottom]"));
        blocks.put(new BlockPos3i(12, 6, 10), BlockStateSpec.parseCanonical("minecraft:oak_door[facing=north,half=lower]"));
        blocks.put(new BlockPos3i(12, 7, 10), BlockStateSpec.parseCanonical("minecraft:oak_door[facing=north,half=upper]"));
        blocks.put(new BlockPos3i(13, 6, 10), BlockStateSpec.parseCanonical("minecraft:red_bed[facing=north,part=foot]"));
        blocks.put(new BlockPos3i(13, 6, 9), BlockStateSpec.parseCanonical("minecraft:red_bed[facing=north,part=head]"));

        Blueprint bp = new Blueprint(
            "batch-test",
            "Batch Test",
            BoundingBox3i.fromPositions(blocks.keySet()),
            blocks,
            List.of(new BlockPos3i(10, 5, 10))
        );
        BlockPos3i anchor = new BlockPos3i(100, 64, 200);
        CreativePlan plan = CreativeBatchPlanner.plan(bp, OVERWORLD, anchor);

        assertEquals("batch-test", plan.blueprintId());
        assertEquals(OVERWORLD, plan.dimension());
        assertEquals(anchor, plan.anchor());
        assertEquals(8, plan.placements().size());
        assertEquals(new BlockPos3i(100, 64, 201), plan.placements().get(0).worldPos());
        assertEquals(BlockStateSpec.of("minecraft:stone"), plan.placements().get(0).state());
        assertEquals(new BlockPos3i(116, 80, 217), plan.placements().get(1).worldPos());
        assertEquals(BlockStateSpec.of("minecraft:oak_planks"), plan.placements().get(1).state());

        int doorLowerIdx = indexOfState(plan.placements(), "minecraft:oak_door[facing=north,half=lower]");
        int doorUpperIdx = indexOfState(plan.placements(), "minecraft:oak_door[facing=north,half=upper]");
        int bedFootIdx = indexOfState(plan.placements(), "minecraft:red_bed[facing=north,part=foot]");
        int bedHeadIdx = indexOfState(plan.placements(), "minecraft:red_bed[facing=north,part=head]");
        assertTrue(doorLowerIdx >= 2 && doorLowerIdx < doorUpperIdx);
        assertTrue(bedFootIdx >= 2 && bedFootIdx < bedHeadIdx);
        assertEquals(new BlockPos3i(103, 65, 200), plan.placements().get(bedHeadIdx).worldPos());

        assertEquals(
            Set.of(
                CellKey.fromBlockPos(OVERWORLD, new BlockPos3i(100, 64, 201)),
                CellKey.fromBlockPos(OVERWORLD, new BlockPos3i(116, 80, 217))
            ),
            plan.affectedCells()
        );
    }

    @Test
    void undoRecorderDeduplicatesFirstSeenAndRestoresTwoPassAndStackEvictsOldest() {
        CreativeUndoRecorder recorder = new CreativeUndoRecorder("job-1", "bp-1", OVERWORLD);
        BlockPos3i ground = new BlockPos3i(0, 64, 0);
        BlockPos3i torchPos = new BlockPos3i(0, 65, 0);
        BlockPos3i doorLower = new BlockPos3i(1, 65, 0);
        BlockPos3i doorUpper = new BlockPos3i(1, 66, 0);

        recorder.recordBeforeWrite(torchPos, BlockStateSpec.of("minecraft:torch"));
        recorder.recordBeforeWrite(torchPos, BlockStateSpec.of("minecraft:stone"));
        recorder.recordBeforeWrite(doorUpper, BlockStateSpec.parseCanonical("minecraft:oak_door[facing=north,half=upper]"));
        recorder.recordBeforeWrite(doorLower, BlockStateSpec.parseCanonical("minecraft:oak_door[facing=north,half=lower]"));
        recorder.recordBeforeWrite(ground, BlockStateSpec.of("minecraft:dirt"));
        recorder.recordBeforeWrite(ground, BlockStateSpec.of("minecraft:air"));

        CreativeUndoEntry entry = recorder.buildEntry();
        assertEquals("job-1", entry.jobId());
        assertEquals(4, entry.restorePlacements().size());
        assertEquals(new CreativePlacement(ground, BlockStateSpec.of("minecraft:dirt")), entry.restorePlacements().get(0));
        assertEquals(
            new CreativePlacement(torchPos, BlockStateSpec.of("minecraft:torch")),
            entry.restorePlacements().stream().filter(p -> p.worldPos().equals(torchPos)).findFirst().orElseThrow()
        );
        int lowerIdx = indexOfState(entry.restorePlacements(), "minecraft:oak_door[facing=north,half=lower]");
        int upperIdx = indexOfState(entry.restorePlacements(), "minecraft:oak_door[facing=north,half=upper]");
        assertTrue(lowerIdx > 0 && lowerIdx < upperIdx);

        CreativeUndoStack stack = new CreativeUndoStack(2);
        CreativeUndoEntry e1 = new CreativeUndoEntry("j1", "b1", OVERWORLD, List.of(), Set.of());
        CreativeUndoEntry e2 = new CreativeUndoEntry("j2", "b2", OVERWORLD, List.of(), Set.of());
        CreativeUndoEntry e3 = new CreativeUndoEntry("j3", "b3", OVERWORLD, List.of(), Set.of());
        stack.push(e1);
        stack.push(e2);
        stack.push(e3);
        assertEquals(2, stack.size());
        assertEquals("j3", stack.pop().orElseThrow().jobId());
        assertEquals("j2", stack.pop().orElseThrow().jobId());
        assertTrue(stack.pop().isEmpty());
        stack.push(e1);
        stack.clear();
        assertEquals(0, stack.size());
    }

    private static int indexOfState(List<CreativePlacement> placements, String canonical) {
        for (int i = 0; i < placements.size(); i++) {
            if (placements.get(i).state().toCanonicalString().equals(canonical)) {
                return i;
            }
        }
        return -1;
    }
}
