package dev.mine3d.spatial;

import java.util.Objects;

public record SectionBlock(
    String blockId,
    boolean solid,
    boolean fluid,
    boolean hazardous,
    boolean opaque
) {
    public SectionBlock {
        Objects.requireNonNull(blockId, "blockId");
        if (blockId.isBlank()) {
            throw new IllegalArgumentException("blockId must not be blank");
        }
    }
}
