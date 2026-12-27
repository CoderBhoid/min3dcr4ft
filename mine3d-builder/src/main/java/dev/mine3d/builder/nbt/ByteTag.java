package dev.mine3d.builder.nbt;

public record ByteTag(byte value) implements NbtTag {
    @Override
    public byte typeId() {
        return TAG_BYTE;
    }
}
