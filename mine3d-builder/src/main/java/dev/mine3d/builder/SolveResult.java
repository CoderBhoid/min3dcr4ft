package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;

import java.util.List;

public record SolveResult(
    List<PlacementStep> steps,
    List<BlockPos3i> scaffoldPositions,
    List<BlockPos3i> unresolvablePositions
) {
    public SolveResult {
        steps = List.copyOf(steps);
        scaffoldPositions = List.copyOf(scaffoldPositions);
        unresolvablePositions = List.copyOf(unresolvablePositions);
    }
}
