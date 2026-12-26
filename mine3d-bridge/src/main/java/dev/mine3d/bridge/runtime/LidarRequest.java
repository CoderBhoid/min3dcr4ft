package dev.mine3d.bridge.runtime;

import java.util.List;
import java.util.Objects;

public record LidarRequest(List<LidarRaySpec> rays, double maxDistance) {
    public LidarRequest {
        Objects.requireNonNull(rays, "rays");
        rays = List.copyOf(rays);
        if (rays.isEmpty()) {
            throw new IllegalArgumentException("LidarRequest rays must not be empty");
        }
        if (!Double.isFinite(maxDistance) || maxDistance <= 0.0) {
            throw new IllegalArgumentException("maxDistance must be finite and > 0");
        }
    }

    public void validateWithin(int maxRays, double maxAllowedDistance) {
        if (rays.size() > maxRays) {
            throw new IllegalArgumentException("Requested " + rays.size() + " lidar rays exceeds max " + maxRays);
        }
        if (maxDistance > maxAllowedDistance) {
            throw new IllegalArgumentException(
                "Requested lidar distance " + maxDistance + " exceeds max " + maxAllowedDistance
            );
        }
    }
}
