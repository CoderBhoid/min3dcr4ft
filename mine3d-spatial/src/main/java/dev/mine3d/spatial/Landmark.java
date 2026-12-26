package dev.mine3d.spatial;

import java.util.Objects;

public record Landmark(String name, DimensionId dimension, BlockPos3i pos, String notes) {
    public Landmark {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Landmark name must not be blank");
        }
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(pos, "pos");
        notes = notes == null ? "" : notes;
    }
}
