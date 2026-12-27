package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record CreativePlan(
    String blueprintId,
    DimensionId dimension,
    BlockPos3i anchor,
    List<CreativePlacement> placements,
    Set<CellKey> affectedCells
) {
    public CreativePlan {
        Objects.requireNonNull(blueprintId, "blueprintId");
        if (blueprintId.isBlank()) {
            throw new IllegalArgumentException("blueprintId must not be blank");
        }
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(placements, "placements");
        Objects.requireNonNull(affectedCells, "affectedCells");
        placements = List.copyOf(placements);
        affectedCells = Collections.unmodifiableSet(new LinkedHashSet<>(affectedCells));
    }
}
