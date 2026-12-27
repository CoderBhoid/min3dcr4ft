package dev.mine3d.builder.nbt;

public record DoubleTag(double value) implements NbtTag {
    @Override
    public byte typeId() {
        return TAG_DOUBLE;
    }
}
