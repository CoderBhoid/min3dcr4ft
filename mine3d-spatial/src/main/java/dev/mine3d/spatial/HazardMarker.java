package dev.mine3d.spatial;

import java.util.Objects;

public record HazardMarker(BlockPos3i pos, HazardKind kind, int severity, long observedTick) {
    public HazardMarker {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(kind, "kind");
    }
}
