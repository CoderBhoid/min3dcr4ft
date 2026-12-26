package dev.mine3d.bridge.runtime;

import dev.mine3d.spatial.BlockPos3i;

import java.util.List;
import java.util.Objects;

public record LidarResult(
    BlockPos3i origin,
    float playerYaw,
    float playerPitch,
    List<LidarHit> hits,
    long tick
) {
    public LidarResult {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(hits, "hits");
        hits = List.copyOf(hits);
    }
}
