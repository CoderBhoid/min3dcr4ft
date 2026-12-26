package dev.mine3d.bridge.runtime;

import dev.mine3d.spatial.BlockPos3i;

public record LidarHit(
    double relYawDegrees,
    double relPitchDegrees,
    boolean hit,
    double distance,
    String blockId,
    BlockPos3i pos,
    String faceNormal
) {
    public LidarHit {
        if (!Double.isFinite(relYawDegrees) || !Double.isFinite(relPitchDegrees)) {
            throw new IllegalArgumentException("LidarHit angles must be finite");
        }
        if (!Double.isFinite(distance) || distance < 0.0) {
            throw new IllegalArgumentException("LidarHit distance must be finite and >= 0");
        }
    }
}
