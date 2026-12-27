package dev.mine3d.builder.nbt;

import java.util.Arrays;
import java.util.Objects;

public record ByteArrayTag(byte[] value) implements NbtTag {
    public ByteArrayTag {
        value = Objects.requireNonNull(value, "value").clone();
    }

    @Override
    public byte[] value() {
        return value.clone();
    }

    @Override
    public byte typeId() {
        return TAG_BYTE_ARRAY;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ByteArrayTag other && Arrays.equals(value, other.value);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(value);
    }

    @Override
    public String toString() {
        return "ByteArrayTag[value=" + Arrays.toString(value) + "]";
    }
}
