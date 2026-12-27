package dev.mine3d.builder.nbt;

import java.util.Arrays;
import java.util.Objects;

public record LongArrayTag(long[] value) implements NbtTag {
    public LongArrayTag {
        value = Objects.requireNonNull(value, "value").clone();
    }

    @Override
    public long[] value() {
        return value.clone();
    }

    @Override
    public byte typeId() {
        return TAG_LONG_ARRAY;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof LongArrayTag other && Arrays.equals(value, other.value);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(value);
    }

    @Override
    public String toString() {
        return "LongArrayTag[value=" + Arrays.toString(value) + "]";
    }
}
