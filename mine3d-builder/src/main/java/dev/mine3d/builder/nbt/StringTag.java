package dev.mine3d.builder.nbt;

import java.util.Objects;

public record StringTag(String value) implements NbtTag {
    public StringTag {
        Objects.requireNonNull(value, "value");
    }

    @Override
    public byte typeId() {
        return TAG_STRING;
    }
}
