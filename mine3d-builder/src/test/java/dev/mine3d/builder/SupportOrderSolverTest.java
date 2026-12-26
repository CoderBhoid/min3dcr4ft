package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SupportOrderSolverTest {
    private static void replayAndVerify(Blueprint bp) {
        SupportOrderSolver solver = new SupportOrderSolver();
        SolveResult result = solver.solve(bp);
        assertTrue(result.unresolvablePositions().isEmpty(), "Unresolvable: " + result.unresolvablePositions());

        Set<BlockPos3i> bpPositions = bp.blocks().keySet();
        for (BlockPos3i scaffold : result.scaffoldPositions()) {
            assertFalse(bpPositions.contains(scaffold), "Scaffold collided with blueprint block at " + scaffold);
        }

        MockVoxelGrid grid = new MockVoxelGrid();
        for (BlockPos3i anchor : bp.supportAnchors()) {
            grid.set(anchor.add(0, -1, 0), BlockStateSpec.of("minecraft:stone"));
        }
        if (bp.supportAnchors().isEmpty()) {
            int groundY = bp.bounds().min().y() - 1;
            for (int x = bp.bounds().min().x(); x <= bp.bounds().max().x(); x++) {
                for (int z = bp.bounds().min().z(); z <= bp.bounds().max().z(); z++) {
                    grid.set(new BlockPos3i(x, groundY, z), BlockStateSpec.of("minecraft:stone"));
                }
            }
        }
        for (BlockPos3i scaffold : result.scaffoldPositions()) {
            grid.set(scaffold, BlockStateSpec.of("minecraft:dirt"));
        }

        for (PlacementStep step : result.steps()) {
            assertTrue(
                grid.hasValidSupport(step.target(), step.state()),
                "Invalid support before placing " + step.state().toCanonicalString() + " at " + step.target()
            );
            grid.applyStep(step);
        }

        for (Map.Entry<BlockPos3i, BlockStateSpec> entry : bp.blocks().entrySet()) {
            BlockStateSpec actual = grid.get(entry.getKey());
            assertEquals(entry.getValue(), actual, "Mismatch at " + entry.getKey());
        }

        List<BlockPos3i> teardown = solver.scaffoldTeardownOrder(result);
        assertEquals(result.scaffoldPositions().size(), teardown.size());
        for (int i = 1; i < teardown.size(); i++) {
            assertTrue(
                teardown.get(i - 1).y() >= teardown.get(i).y(),
                "Scaffold teardown must proceed top-down"
            );
            assertFalse(bpPositions.contains(teardown.get(i)));
        }
    }

    @Test
    void replaysHouseAndCastleMacrosWithValidSupportAndSingleStepMultiPartBlocks() {
        Blueprint house = HouseMacro.generate(new HouseSpec(7, 7, 4, 3, Map.of()));
        replayAndVerify(house);

        SolveResult houseResult = new SupportOrderSolver().solve(house);
        List<PlacementStep> doorSteps = houseResult.steps().stream()
            .filter(s -> s.state().isDoor())
            .toList();
        assertEquals(1, doorSteps.size());
        assertEquals(List.of(doorSteps.getFirst().target().add(0, 1, 0)), doorSteps.getFirst().reservedPositions());

        List<PlacementStep> bedSteps = houseResult.steps().stream()
            .filter(s -> s.state().isBed())
            .toList();
        assertEquals(1, bedSteps.size());
        assertEquals(1, bedSteps.getFirst().reservedPositions().size());

        Blueprint castle = CastleMacro.generate(new CastleSpec("medieval", 17, 17, 5, 4, 2, Map.of()));
        replayAndVerify(castle);
    }

    @Test
    void handlesGravityWallAttachmentsDoorsBedsAndOverhangScaffolds() {
        Map<BlockPos3i, BlockStateSpec> blocks = new LinkedHashMap<>();
        blocks.put(new BlockPos3i(0, 0, 0), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(0, 1, 0), BlockStateSpec.of("minecraft:sand"));
        blocks.put(new BlockPos3i(1, 0, 0), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(1, 1, 0), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(1, 1, 1), BlockStateSpec.of("minecraft:wall_torch", Map.of("facing", "south")));
        blocks.put(new BlockPos3i(2, 0, 0), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(2, 1, 0), BlockStateSpec.of("minecraft:oak_door", Map.of("half", "lower", "facing", "north")));
        blocks.put(new BlockPos3i(2, 2, 0), BlockStateSpec.of("minecraft:oak_door", Map.of("half", "upper", "facing", "north")));
        blocks.put(new BlockPos3i(4, 0, 0), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(4, 1, 0), BlockStateSpec.of("minecraft:red_bed", Map.of("part", "foot", "facing", "east")));
        blocks.put(new BlockPos3i(5, 1, 0), BlockStateSpec.of("minecraft:red_bed", Map.of("part", "head", "facing", "east")));
        blocks.put(new BlockPos3i(5, 0, 0), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(8, 3, 0), BlockStateSpec.of("minecraft:stone_bricks"));

        Blueprint bp = new Blueprint(
            "fixture",
            "Fixture",
            BoundingBox3i.fromPositions(blocks.keySet()),
            blocks,
            List.of(
                new BlockPos3i(0, 0, 0),
                new BlockPos3i(1, 0, 0),
                new BlockPos3i(2, 0, 0),
                new BlockPos3i(4, 0, 0),
                new BlockPos3i(5, 0, 0)
            )
        );

        replayAndVerify(bp);

        SupportOrderSolver solver = new SupportOrderSolver();
        SolveResult result = solver.solve(bp);
        assertFalse(result.scaffoldPositions().isEmpty());
        Set<BlockPos3i> scaffoldSet = new HashSet<>(result.scaffoldPositions());
        assertTrue(scaffoldSet.contains(new BlockPos3i(8, 2, 0)));
        assertTrue(scaffoldSet.stream().noneMatch(blocks::containsKey));
    }

    @Test
    void computesDirectionalPlacementMetadataForStairsSlabsLogsDoorsTrapdoorsAndBeds() {
        Map<BlockPos3i, BlockStateSpec> blocks = new LinkedHashMap<>();
        for (int x = 0; x <= 6; x++) {
            blocks.put(new BlockPos3i(x, 0, 0), BlockStateSpec.of("minecraft:stone"));
        }
        blocks.put(new BlockPos3i(0, 1, 0), BlockStateSpec.of("minecraft:oak_stairs", Map.of("facing", "north", "half", "bottom")));
        blocks.put(new BlockPos3i(1, 1, 0), BlockStateSpec.of("minecraft:oak_stairs", Map.of("facing", "east", "half", "top")));
        blocks.put(new BlockPos3i(2, 1, 0), BlockStateSpec.of("minecraft:oak_slab", Map.of("type", "top")));
        blocks.put(new BlockPos3i(3, 1, 0), BlockStateSpec.of("minecraft:oak_slab", Map.of("type", "bottom")));
        blocks.put(new BlockPos3i(4, 1, 0), BlockStateSpec.of("minecraft:oak_log", Map.of("axis", "y")));
        blocks.put(new BlockPos3i(5, 1, 0), BlockStateSpec.of("minecraft:oak_door", Map.of("half", "lower", "facing", "south")));
        blocks.put(new BlockPos3i(5, 2, 0), BlockStateSpec.of("minecraft:oak_door", Map.of("half", "upper", "facing", "south")));
        blocks.put(new BlockPos3i(6, 1, 0), BlockStateSpec.of("minecraft:oak_trapdoor", Map.of("half", "top", "facing", "west")));
        blocks.put(new BlockPos3i(0, 0, 2), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(0, 0, 3), BlockStateSpec.of("minecraft:stone"));
        blocks.put(new BlockPos3i(0, 1, 2), BlockStateSpec.of("minecraft:red_bed", Map.of("part", "foot", "facing", "south")));
        blocks.put(new BlockPos3i(0, 1, 3), BlockStateSpec.of("minecraft:red_bed", Map.of("part", "head", "facing", "south")));
        blocks.put(new BlockPos3i(2, 2, 0), BlockStateSpec.of("minecraft:oak_log", Map.of("axis", "x")));
        blocks.put(new BlockPos3i(4, 2, 0), BlockStateSpec.of("minecraft:oak_log", Map.of("axis", "z")));

        Blueprint bp = new Blueprint(
            "directional",
            "Directional",
            BoundingBox3i.fromPositions(blocks.keySet()),
            blocks,
            List.of(
                new BlockPos3i(0, 0, 0),
                new BlockPos3i(1, 0, 0),
                new BlockPos3i(2, 0, 0),
                new BlockPos3i(3, 0, 0),
                new BlockPos3i(4, 0, 0),
                new BlockPos3i(5, 0, 0),
                new BlockPos3i(6, 0, 0),
                new BlockPos3i(0, 0, 2),
                new BlockPos3i(0, 0, 3)
            )
        );

        SolveResult result = new SupportOrderSolver().solve(bp);
        Map<BlockPos3i, PlacementStep> byTarget = new LinkedHashMap<>();
        for (PlacementStep step : result.steps()) {
            byTarget.put(step.target(), step);
        }

        PlacementStep bottomStair = byTarget.get(new BlockPos3i(0, 1, 0));
        assertEquals(0.25, bottomStair.hitY(), 1e-6);
        assertEquals(180.0f, bottomStair.yaw(), 1e-4f);

        PlacementStep topStair = byTarget.get(new BlockPos3i(1, 1, 0));
        assertEquals(0.75, topStair.hitY(), 1e-6);
        assertEquals(-90.0f, topStair.yaw(), 1e-4f);

        assertEquals(0.75, byTarget.get(new BlockPos3i(2, 1, 0)).hitY(), 1e-6);
        assertEquals(0.25, byTarget.get(new BlockPos3i(3, 1, 0)).hitY(), 1e-6);

        PlacementStep logY = byTarget.get(new BlockPos3i(4, 1, 0));
        assertTrue(logY.clickFace() == Face.UP || logY.clickFace() == Face.DOWN);

        PlacementStep logX = byTarget.get(new BlockPos3i(2, 2, 0));
        assertTrue(logX.clickFace() == Face.EAST || logX.clickFace() == Face.WEST);

        PlacementStep logZ = byTarget.get(new BlockPos3i(4, 2, 0));
        assertTrue(logZ.clickFace() == Face.NORTH || logZ.clickFace() == Face.SOUTH);

        PlacementStep door = byTarget.get(new BlockPos3i(5, 1, 0));
        assertEquals(Face.UP, door.clickFace());
        assertEquals(new BlockPos3i(5, 0, 0), door.supportPos());
        assertEquals(0.0f, door.yaw(), 1e-4f);
        assertEquals(List.of(new BlockPos3i(5, 2, 0)), door.reservedPositions());

        PlacementStep trapdoor = byTarget.get(new BlockPos3i(6, 1, 0));
        assertEquals(0.75, trapdoor.hitY(), 1e-6);
        assertEquals(90.0f, trapdoor.yaw(), 1e-4f);

        PlacementStep bed = byTarget.get(new BlockPos3i(0, 1, 2));
        assertEquals(Face.UP, bed.clickFace());
        assertEquals(new BlockPos3i(0, 0, 2), bed.supportPos());
        assertEquals(0.0f, bed.yaw(), 1e-4f);
        assertEquals(List.of(new BlockPos3i(0, 1, 3)), bed.reservedPositions());
    }
}
