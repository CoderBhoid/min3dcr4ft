package dev.mine3d.builder.nbt;

public record FloatTag(float value) implements NbtTag {
    @Override
    public byte typeId() {
        return TAG_FLOAT;
    }
}
