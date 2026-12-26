package dev.mine3d.spatial;

import java.util.Map;
import java.util.Objects;

public record InteractableRecord(
    BlockPos3i pos,
    InteractableKind kind,
    String blockId,
    Map<String, Integer> containerSummary,
    long observedTick
) {
    public InteractableRecord {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(blockId, "blockId");
        if (blockId.isBlank()) {
            throw new IllegalArgumentException("blockId must not be blank");
        }
        containerSummary = Map.copyOf(containerSummary);
    }
}
