package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;

import java.util.List;

public record PlacementStep(
    BlockPos3i target,
    BlockStateSpec state,
    BlockPos3i supportPos,
    Face clickFace,
    double hitY,
    float yaw,
    float pitch,
    boolean requiresScaffold,
    List<BlockPos3i> reservedPositions
) {
    public PlacementStep {
        reservedPositions = List.copyOf(reservedPositions);
    }
}
