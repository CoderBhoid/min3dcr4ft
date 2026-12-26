package dev.mine3d.spatial;

import java.util.Objects;

public record DimensionId(String value) {
    public DimensionId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("DimensionId must not be blank");
        }
    }
}
