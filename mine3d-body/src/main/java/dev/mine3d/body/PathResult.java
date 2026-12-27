package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.List;
import java.util.Objects;

public sealed interface PathResult permits PathResult.Found, PathResult.Unreachable {
    record Found(
        List<BlockPos3i> path,
        List<PathStep> steps,
        double totalCost,
        int nodesExpanded
    ) implements PathResult {
        public Found {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(steps, "steps");
            path = List.copyOf(path);
            steps = List.copyOf(steps);
            if (path.size() != steps.size()) {
                throw new IllegalArgumentException("steps size must match path size");
            }
            if (nodesExpanded < 0) {
                throw new IllegalArgumentException("nodesExpanded must be >= 0");
            }
        }

        public Found(List<BlockPos3i> path, double totalCost, int nodesExpanded) {
            this(path, synthesizeWalkSteps(path), totalCost, nodesExpanded);
        }

        private static List<PathStep> synthesizeWalkSteps(List<BlockPos3i> path) {
            Objects.requireNonNull(path, "path");
            return path.stream()
                .map(pos -> new PathStep(pos, MoveType.WALK, false, BridgeMode.NONE, null))
                .toList();
        }
    }

    record Unreachable(String reason, int nodesExpanded) implements PathResult {
        public Unreachable {
            Objects.requireNonNull(reason, "reason");
            if (reason.isBlank()) {
                throw new IllegalArgumentException("reason must not be blank");
            }
            if (nodesExpanded < 0) {
                throw new IllegalArgumentException("nodesExpanded must be >= 0");
            }
        }
    }
}
