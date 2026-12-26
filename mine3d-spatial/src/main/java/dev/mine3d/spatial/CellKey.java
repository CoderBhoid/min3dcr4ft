package dev.mine3d.spatial;

import java.util.Objects;

public record CellKey(DimensionId dimension, int cx, int cy, int cz) {
    public CellKey {
        Objects.requireNonNull(dimension, "dimension");
    }

    public static CellKey fromBlockPos(DimensionId dimension, BlockPos3i pos) {
        Objects.requireNonNull(pos, "pos");
        return new CellKey(dimension, pos.chunkX(), pos.chunkY(), pos.chunkZ());
    }
}
