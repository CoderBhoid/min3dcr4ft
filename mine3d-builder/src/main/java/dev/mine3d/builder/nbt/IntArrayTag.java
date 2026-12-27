package dev.mine3d.builder.nbt;

import java.util.Arrays;
import java.util.Objects;

public record IntArrayTag(int[] value) implements NbtTag {
    public IntArrayTag {
        value = Objects.requireNonNull(value, "value").clone();
    }

    @Override
    public int[] value() {
        return value.clone();
    }

    @Override
    public byte typeId() {
        return TAG_INT_ARRAY;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof IntArrayTag other && Arrays.equals(value, other.value);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(value);
    }

    @Override
    public String toString() {
        return "IntArrayTag[value=" + Arrays.toString(value) + "]";
    }
}
