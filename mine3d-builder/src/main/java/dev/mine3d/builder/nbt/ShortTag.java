package dev.mine3d.builder.nbt;

public record ShortTag(short value) implements NbtTag {
    @Override
    public byte typeId() {
        return TAG_SHORT;
    }
}
