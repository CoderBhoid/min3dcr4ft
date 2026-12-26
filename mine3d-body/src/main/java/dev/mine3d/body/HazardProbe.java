package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.HazardKind;

import java.util.Objects;

public record HazardProbe(BlockPos3i pos, HazardKind kind) {
    public HazardProbe {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(kind, "kind");
    }
}
