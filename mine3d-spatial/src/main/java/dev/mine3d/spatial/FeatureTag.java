package dev.mine3d.spatial;

import java.util.Objects;

public record FeatureTag(String value) {
    public FeatureTag {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("FeatureTag must not be blank");
        }
    }
}
