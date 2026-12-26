package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

public interface PathingBackend {
    String backendId();

    PathResult findPath(
        WalkabilityGrid grid,
        BlockPos3i start,
        BlockPos3i goal,
        PathingConstraints constraints
    );
}
