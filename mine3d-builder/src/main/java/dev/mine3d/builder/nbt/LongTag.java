package dev.mine3d.builder.nbt;

public record LongTag(long value) implements NbtTag {
    @Override
    public byte typeId() {
        return TAG_LONG;
    }
}
