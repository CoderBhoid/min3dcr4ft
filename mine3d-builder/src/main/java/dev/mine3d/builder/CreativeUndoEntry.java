package dev.mine3d.builder;

import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record CreativeUndoEntry(
    String jobId,
    String blueprintId,
    DimensionId dimension,
    List<CreativePlacement> restorePlacements,
    Set<CellKey> affectedCells
) {
    public CreativeUndoEntry {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(blueprintId, "blueprintId");
        if (jobId.isBlank()) {
            throw new IllegalArgumentException("jobId must not be blank");
        }
        if (blueprintId.isBlank()) {
            throw new IllegalArgumentException("blueprintId must not be blank");
        }
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(restorePlacements, "restorePlacements");
        Objects.requireNonNull(affectedCells, "affectedCells");
        restorePlacements = List.copyOf(restorePlacements);
        affectedCells = Collections.unmodifiableSet(new LinkedHashSet<>(affectedCells));
    }
}
