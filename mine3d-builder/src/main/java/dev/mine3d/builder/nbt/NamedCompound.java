package dev.mine3d.builder.nbt;

import java.util.Objects;

public record NamedCompound(String name, CompoundTag tag) {
    public NamedCompound {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(tag, "tag");
    }
}
