package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Objects;

public record BodyStatusInfo(
    BodyState state,
    String goalSummary,
    BlockPos3i currentWaypoint,
    int remainingWaypoints,
    int stuckRetries,
    String activeReflex,
    String lastInterruptReason,
    long goalElapsedTicks
) {
    public BodyStatusInfo {
        Objects.requireNonNull(state, "state");
    }
}
