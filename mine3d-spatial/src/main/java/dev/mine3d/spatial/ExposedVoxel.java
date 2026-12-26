package dev.mine3d.spatial;

import java.util.Objects;

public record ExposedVoxel(
    int y,
    String blockId,
    boolean walkable,
    boolean fluid,
    boolean hazardous
) {
    public ExposedVoxel {
        Objects.requireNonNull(blockId, "blockId");
        if (blockId.isBlank()) {
            throw new IllegalArgumentException("blockId must not be blank");
        }
    }
}
