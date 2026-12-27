package dev.mine3d.builder.nbt;

public record IntTag(int value) implements NbtTag {
    @Override
    public byte typeId() {
        return TAG_INT;
    }
}
