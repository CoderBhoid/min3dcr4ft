package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DoorTraversalTest {
    private final PathingBackend pathfinder = new NativeAStarPathfinder();

    private static Map<BlockPos3i, CellCondition> twoRoomsSeparatedByWall() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        for (int x = 0; x <= 4; x++) {
            for (int z = -1; z <= 1; z++) {
                cells.put(new BlockPos3i(x, -1, z), CellCondition.SOLID);
            }
        }
        for (int z = -1; z <= 1; z++) {
            cells.put(new BlockPos3i(2, 0, z), CellCondition.SOLID);
            cells.put(new BlockPos3i(2, 1, z), CellCondition.SOLID);
        }
        return cells;
    }

    @Test
    void returnsFirstBlockingClosedWoodenDoorPosition() {
        Map<BlockPos3i, CellCondition> cells = twoRoomsSeparatedByWall();
        BlockPos3i doorLower = new BlockPos3i(2, 0, 0);
        BlockPos3i doorUpper = new BlockPos3i(2, 1, 0);
        Set<BlockPos3i> doors = Set.of(doorLower, doorUpper);
        WalkabilityGrid grid = pos -> cells.getOrDefault(pos, CellCondition.AIR);

        Optional<BlockPos3i> result = DoorTraversal.findFirstBlockingDoor(
            pathfinder,
            grid,
            PathingConstraints.defaults(),
            new BlockPos3i(0, 0, 0),
            new BlockPos3i(4, 0, 0),
            doors::contains
        );

        assertEquals(Optional.of(doorLower), result);
    }

    @Test
    void returnsUpperDoorVoxelWhenOnlyUpperHalfIsClosed() {
        Map<BlockPos3i, CellCondition> cells = twoRoomsSeparatedByWall();
        cells.put(new BlockPos3i(2, 0, 0), CellCondition.AIR);
        BlockPos3i doorUpper = new BlockPos3i(2, 1, 0);
        Set<BlockPos3i> doors = Set.of(doorUpper);
        WalkabilityGrid grid = pos -> cells.getOrDefault(pos, CellCondition.AIR);

        Optional<BlockPos3i> result = DoorTraversal.findFirstBlockingDoor(
            pathfinder,
            grid,
            PathingConstraints.defaults(),
            new BlockPos3i(0, 0, 0),
            new BlockPos3i(4, 0, 0),
            doors::contains
        );

        assertEquals(Optional.of(doorUpper), result);
    }

    @Test
    void returnsEmptyWhenPathIsAlreadyOpenOrBlockedByNonDoor() {
        Map<BlockPos3i, CellCondition> openCells = twoRoomsSeparatedByWall();
        openCells.put(new BlockPos3i(2, 0, 0), CellCondition.AIR);
        openCells.put(new BlockPos3i(2, 1, 0), CellCondition.AIR);
        WalkabilityGrid openGrid = pos -> openCells.getOrDefault(pos, CellCondition.AIR);

        assertEquals(
            Optional.empty(),
            DoorTraversal.findFirstBlockingDoor(
                pathfinder,
                openGrid,
                PathingConstraints.defaults(),
                new BlockPos3i(0, 0, 0),
                new BlockPos3i(4, 0, 0),
                pos -> false
            )
        );

        Map<BlockPos3i, CellCondition> sealedCells = twoRoomsSeparatedByWall();
        WalkabilityGrid sealedGrid = pos -> sealedCells.getOrDefault(pos, CellCondition.AIR);

        assertEquals(
            Optional.empty(),
            DoorTraversal.findFirstBlockingDoor(
                pathfinder,
                sealedGrid,
                PathingConstraints.defaults(),
                new BlockPos3i(0, 0, 0),
                new BlockPos3i(4, 0, 0),
                pos -> false
            )
        );
    }
}
