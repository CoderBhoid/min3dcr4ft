package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeAStarPathfinderTest {
    private final NativeAStarPathfinder pathfinder = new NativeAStarPathfinder();

    private static Map<BlockPos3i, CellCondition> flatFloor(int minX, int maxX, int minZ, int maxZ, int floorY) {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                cells.put(new BlockPos3i(x, floorY, z), CellCondition.SOLID);
            }
        }
        return cells;
    }

    private static WalkabilityGrid gridFrom(Map<BlockPos3i, CellCondition> cells) {
        return pos -> cells.getOrDefault(pos, CellCondition.AIR);
    }

    @Test
    void routesStraightAcrossFlatFloor() {
        WalkabilityGrid grid = gridFrom(flatFloor(0, 6, -1, 1, -1));
        BlockPos3i start = new BlockPos3i(0, 0, 0);
        BlockPos3i goal = new BlockPos3i(5, 0, 0);

        PathResult.Found found = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(grid, start, goal, PathingConstraints.defaults())
        );

        assertEquals("native-astar", pathfinder.backendId());
        assertEquals(
            List.of(
                new BlockPos3i(0, 0, 0),
                new BlockPos3i(1, 0, 0),
                new BlockPos3i(2, 0, 0),
                new BlockPos3i(3, 0, 0),
                new BlockPos3i(4, 0, 0),
                new BlockPos3i(5, 0, 0)
            ),
            found.path()
        );
        assertEquals(5.0, found.totalCost(), 1e-6);
        assertTrue(found.nodesExpanded() > 0);
    }

    @Test
    void detoursAroundLavaPool() {
        Map<BlockPos3i, CellCondition> cells = flatFloor(0, 6, -2, 2, -1);
        cells.put(new BlockPos3i(2, -1, 0), CellCondition.HAZARD_LAVA);
        cells.put(new BlockPos3i(3, -1, 0), CellCondition.HAZARD_LAVA);
        cells.put(new BlockPos3i(4, 0, 0), CellCondition.HAZARD_FIRE);
        WalkabilityGrid grid = gridFrom(cells);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        BlockPos3i goal = new BlockPos3i(6, 0, 0);

        PathResult.Found found = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(grid, start, goal, PathingConstraints.defaults())
        );

        assertEquals(start, found.path().getFirst());
        assertEquals(goal, found.path().getLast());
        assertFalse(found.path().contains(new BlockPos3i(2, 0, 0)));
        assertFalse(found.path().contains(new BlockPos3i(3, 0, 0)));
        assertFalse(found.path().contains(new BlockPos3i(4, 0, 0)));
    }

    @Test
    void refusesLethalCliffDropAndRoutesAround() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        for (int x = 0; x <= 4; x++) {
            cells.put(new BlockPos3i(x, -1, 2), CellCondition.SOLID);
        }
        cells.put(new BlockPos3i(0, 3, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, 3, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(0, 1, 1), CellCondition.SOLID);
        for (int x = 2; x <= 4; x++) {
            cells.put(new BlockPos3i(x, -1, 0), CellCondition.SOLID);
            cells.put(new BlockPos3i(x, -1, 1), CellCondition.SOLID);
        }

        WalkabilityGrid grid = gridFrom(cells);
        BlockPos3i start = new BlockPos3i(0, 4, 0);
        BlockPos3i goal = new BlockPos3i(4, 0, 0);

        PathResult.Found found = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(grid, start, goal, new PathingConstraints(3, 4096, false, true))
        );

        assertEquals(start, found.path().getFirst());
        assertEquals(goal, found.path().getLast());
        for (int i = 1; i < found.path().size(); i++) {
            int drop = found.path().get(i - 1).y() - found.path().get(i).y();
            assertTrue(drop <= 3, "Exceeded maxSafeDrop at index " + i + ": drop=" + drop);
        }
        assertFalse(found.path().contains(new BlockPos3i(1, 4, 0)));
    }

    @Test
    void climbsOneBlockStairStepAndChecksStepUpHeadroom() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, 0, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(2, 0, 0), CellCondition.SOLID);

        WalkabilityGrid grid = gridFrom(cells);
        BlockPos3i start = new BlockPos3i(0, 0, 0);
        BlockPos3i goal = new BlockPos3i(2, 1, 0);

        PathResult.Found found = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(grid, start, goal, PathingConstraints.defaults())
        );
        assertEquals(
            List.of(new BlockPos3i(0, 0, 0), new BlockPos3i(1, 1, 0), new BlockPos3i(2, 1, 0)),
            found.path()
        );

        cells.put(new BlockPos3i(0, 2, 0), CellCondition.SOLID);
        assertInstanceOf(
            PathResult.Unreachable.class,
            pathfinder.findPath(gridFrom(cells), start, goal, PathingConstraints.defaults())
        );
    }

    @Test
    void respectsTwoBlockHeadClearanceAndDetoursAroundLowTunnel() {
        Map<BlockPos3i, CellCondition> cells = flatFloor(0, 4, -2, 2, -1);
        cells.put(new BlockPos3i(2, 1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(2, 1, 1), CellCondition.SOLID);
        cells.put(new BlockPos3i(2, 1, -1), CellCondition.SOLID);
        WalkabilityGrid grid = gridFrom(cells);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        BlockPos3i goal = new BlockPos3i(4, 0, 0);

        PathResult.Found found = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(grid, start, goal, PathingConstraints.defaults())
        );

        assertEquals(start, found.path().getFirst());
        assertEquals(goal, found.path().getLast());
        assertFalse(found.path().contains(new BlockPos3i(2, 0, 0)));
        assertFalse(found.path().contains(new BlockPos3i(2, 0, 1)));
        assertFalse(found.path().contains(new BlockPos3i(2, 0, -1)));
    }

    @Test
    void returnsUnreachableWhenBoxedInOrExceedingNodeBudget() {
        Map<BlockPos3i, CellCondition> boxed = flatFloor(0, 5, -1, 1, -1);
        boxed.put(new BlockPos3i(1, 0, 0), CellCondition.SOLID);
        boxed.put(new BlockPos3i(1, 1, 0), CellCondition.SOLID);
        boxed.put(new BlockPos3i(-1, 0, 0), CellCondition.SOLID);
        boxed.put(new BlockPos3i(-1, 1, 0), CellCondition.SOLID);
        boxed.put(new BlockPos3i(0, 0, 1), CellCondition.SOLID);
        boxed.put(new BlockPos3i(0, 1, 1), CellCondition.SOLID);
        boxed.put(new BlockPos3i(0, 0, -1), CellCondition.SOLID);
        boxed.put(new BlockPos3i(0, 1, -1), CellCondition.SOLID);

        PathResult.Unreachable trapped = assertInstanceOf(
            PathResult.Unreachable.class,
            pathfinder.findPath(
                gridFrom(boxed),
                new BlockPos3i(0, 0, 0),
                new BlockPos3i(5, 0, 0),
                PathingConstraints.defaults()
            )
        );
        assertTrue(trapped.nodesExpanded() > 0);

        WalkabilityGrid open = gridFrom(flatFloor(0, 20, -2, 2, -1));
        PathResult.Unreachable budgetExceeded = assertInstanceOf(
            PathResult.Unreachable.class,
            pathfinder.findPath(
                open,
                new BlockPos3i(0, 0, 0),
                new BlockPos3i(20, 0, 0),
                new PathingConstraints(3, 5, false, true)
            )
        );
        assertEquals(5, budgetExceeded.nodesExpanded());
    }
}
