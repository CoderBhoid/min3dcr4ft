package dev.mine3d.bridge.runtime;

import java.util.Objects;

public record BuildProgressSnapshot(
    String jobId,
    String blueprintId,
    String mode,
    String state,
    int placedBlocks,
    int totalBlocks,
    int failedBlocks,
    long elapsedTicks,
    double serverMspt,
    String lastError,
    int undoStackDepth
) {
    public BuildProgressSnapshot {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(state, "state");
    }

    public static BuildProgressSnapshot idle() {
        return new BuildProgressSnapshot(null, null, "none", "IDLE", 0, 0, 0, 0L, 0.0, null, 0);
    }
}
