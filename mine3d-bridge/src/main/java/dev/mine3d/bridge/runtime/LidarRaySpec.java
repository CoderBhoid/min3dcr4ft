package dev.mine3d.bridge.runtime;

public record LidarRaySpec(double relYawDegrees, double relPitchDegrees) {
    public LidarRaySpec {
        if (!Double.isFinite(relYawDegrees) || !Double.isFinite(relPitchDegrees)) {
            throw new IllegalArgumentException("Lidar ray angles must be finite");
        }
    }
}
