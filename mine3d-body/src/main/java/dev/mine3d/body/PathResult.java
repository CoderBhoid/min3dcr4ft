package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.List;
import java.util.Objects;

public sealed interface PathResult permits PathResult.Found, PathResult.Unreachable {
    record Found(List<BlockPos3i> path, double totalCost, int nodesExpanded) implements PathResult {
        public Found {
            Objects.requireNonNull(path, "path");
            path = List.copyOf(path);
            if (nodesExpanded < 0) {
                throw new IllegalArgumentException("nodesExpanded must be >= 0");
            }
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
