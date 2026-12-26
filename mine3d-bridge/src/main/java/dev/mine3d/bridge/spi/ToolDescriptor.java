package dev.mine3d.bridge.spi;

import java.util.Objects;

public record ToolDescriptor(String name, String description, String jsonSchema) {
    public ToolDescriptor {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(jsonSchema, "jsonSchema");
        if (name.isBlank()) {
            throw new IllegalArgumentException("ToolDescriptor name must not be blank");
        }
    }
}
