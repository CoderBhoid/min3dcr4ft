package dev.mine3d.builder.nbt;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record CompoundTag(Map<String, NbtTag> entries) implements NbtTag {
    public CompoundTag {
        Objects.requireNonNull(entries, "entries");
        LinkedHashMap<String, NbtTag> copy = new LinkedHashMap<>(entries.size());
        for (Map.Entry<String, NbtTag> entry : entries.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "compound key");
            NbtTag value = Objects.requireNonNull(entry.getValue(), "compound value for key " + key);
            copy.put(key, value);
        }
        entries = Collections.unmodifiableMap(copy);
    }

    @Override
    public byte typeId() {
        return TAG_COMPOUND;
    }

    public byte getByte(String key) {
        return require(key, ByteTag.class).value();
    }

    public short getShort(String key) {
        return require(key, ShortTag.class).value();
    }

    public int getInt(String key) {
        return require(key, IntTag.class).value();
    }

    public long getLong(String key) {
        return require(key, LongTag.class).value();
    }

    public String getString(String key) {
        return require(key, StringTag.class).value();
    }

    public byte[] getByteArray(String key) {
        return require(key, ByteArrayTag.class).value();
    }

    public int[] getIntArray(String key) {
        return require(key, IntArrayTag.class).value();
    }

    public long[] getLongArray(String key) {
        return require(key, LongArrayTag.class).value();
    }

    public ListTag getList(String key) {
        return require(key, ListTag.class);
    }

    public CompoundTag getCompound(String key) {
        return require(key, CompoundTag.class);
    }

    public boolean contains(String key) {
        Objects.requireNonNull(key, "key");
        return entries.containsKey(key);
    }

    public int size() {
        return entries.size();
    }

    private <T extends NbtTag> T require(String key, Class<T> type) {
        Objects.requireNonNull(key, "key");
        NbtTag tag = entries.get(key);
        if (tag == null) {
            throw new IllegalArgumentException("Missing NBT key: " + key);
        }
        if (!type.isInstance(tag)) {
            throw new IllegalArgumentException(
                "NBT key '" + key + "' expected " + type.getSimpleName() + ", got " + tag.getClass().getSimpleName()
            );
        }
        return type.cast(tag);
    }
}
