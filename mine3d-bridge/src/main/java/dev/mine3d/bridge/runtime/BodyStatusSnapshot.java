package dev.mine3d.bridge.runtime;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Objects;

public record BodyStatusSnapshot(
    String state,
    String goalSummary,
    BlockPos3i currentWaypoint,
    int remainingWaypoints,
    int stuckRetries,
    String activeReflex,
    String lastInterruptReason,
    long goalElapsedTicks
) {
    public BodyStatusSnapshot {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(goalSummary, "goalSummary");
    }

    public static BodyStatusSnapshot idle() {
        return new BodyStatusSnapshot("IDLE", "none", null, 0, 0, null, null, 0L);
    }
}
