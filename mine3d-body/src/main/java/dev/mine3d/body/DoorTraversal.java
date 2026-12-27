package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

public final class DoorTraversal {
    private DoorTraversal() {
    }

    public static Optional<BlockPos3i> findFirstBlockingDoor(
        PathingBackend pathfinder,
        WalkabilityGrid baseGrid,
        PathingConstraints constraints,
        BlockPos3i start,
        BlockPos3i goal,
        Predicate<BlockPos3i> isClosedWoodenDoor
    ) {
        Objects.requireNonNull(pathfinder, "pathfinder");
        Objects.requireNonNull(baseGrid, "baseGrid");
        Objects.requireNonNull(constraints, "constraints");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(goal, "goal");
        Objects.requireNonNull(isClosedWoodenDoor, "isClosedWoodenDoor");

        WalkabilityGrid overlay = pos -> isClosedWoodenDoor.test(pos) ? CellCondition.AIR : baseGrid.cellAt(pos);
        PathResult result = pathfinder.findPath(overlay, start, goal, constraints);
        if (result instanceof PathResult.Found found) {
            for (BlockPos3i pos : found.path()) {
                if (isClosedWoodenDoor.test(pos)) {
                    return Optional.of(pos);
                }
                BlockPos3i head = pos.add(0, 1, 0);
                if (isClosedWoodenDoor.test(head)) {
                    return Optional.of(head);
                }
            }
        }
        return Optional.empty();
    }
}
