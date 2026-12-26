package dev.mine3d.spatial;

import java.util.List;
import java.util.Objects;

public record InnerShell(List<InnerCell> cells) {
    public InnerShell {
        cells = List.copyOf(cells);
    }

    public static InnerShell empty() {
        return new InnerShell(List.of());
    }

    public record InnerCell(
        BlockPos3i pos,
        String blockId,
        boolean walkable,
        boolean solidFooting,
        int dropDepth,
        int headroom,
        boolean fluid,
        HazardKind hazard,
        InteractableKind interactable
    ) {
        public InnerCell {
            Objects.requireNonNull(pos, "pos");
            Objects.requireNonNull(blockId, "blockId");
            if (blockId.isBlank()) {
                throw new IllegalArgumentException("blockId must not be blank");
            }
        }
    }
}
