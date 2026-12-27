package dev.mine3d.builder.schem;

import dev.mine3d.builder.BlockStateSpec;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.BlueprintCodec;
import dev.mine3d.builder.BoundingBox3i;
import dev.mine3d.builder.nbt.ByteArrayTag;
import dev.mine3d.builder.nbt.CompoundTag;
import dev.mine3d.builder.nbt.IntArrayTag;
import dev.mine3d.builder.nbt.IntTag;
import dev.mine3d.builder.nbt.NamedCompound;
import dev.mine3d.builder.nbt.NbtIo;
import dev.mine3d.builder.nbt.NbtTag;
import dev.mine3d.builder.nbt.ShortTag;
import dev.mine3d.builder.nbt.StringTag;
import dev.mine3d.spatial.BlockPos3i;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class SpongeSchemCodec implements BlueprintCodec {
    public static final int DEFAULT_DATA_VERSION = 4325;
    private static final SpongeSchemCodec V2 = new SpongeSchemCodec(2, DEFAULT_DATA_VERSION);
    private static final SpongeSchemCodec V3 = new SpongeSchemCodec(3, DEFAULT_DATA_VERSION);

    private final int version;
    private final int dataVersion;

    private SpongeSchemCodec(int version, int dataVersion) {
        this.version = version;
        this.dataVersion = dataVersion;
    }

    public static SpongeSchemCodec v2() {
        return V2;
    }

    public static SpongeSchemCodec v3() {
        return V3;
    }

    public static Blueprint decodeAuto(byte[] data) {
        NamedCompound named = readNbt(data);
        CompoundTag root = named.tag();
        if (root.contains("Schematic") && root.entries().get("Schematic") instanceof CompoundTag inner) {
            return decodeV3Compound(inner);
        }
        if (root.contains("Version")) {
            int ver = root.getInt("Version");
            if (ver == 3 && root.contains("Blocks")) {
                return decodeV3Compound(root);
            }
            if (ver == 2 && root.contains("Palette") && root.contains("BlockData")) {
                return decodeV2Compound(root);
            }
        }
        throw new IllegalArgumentException("Unrecognized Sponge schematic format");
    }

    @Override
    public String formatId() {
        return "schem_v" + version;
    }

    @Override
    public byte[] encode(Blueprint blueprint) {
        Objects.requireNonNull(blueprint, "blueprint");
        BoundingBox3i bounds = blueprint.bounds();
        int width = bounds.sizeX();
        int height = bounds.sizeY();
        int length = bounds.sizeZ();
        if (width > Short.MAX_VALUE || height > Short.MAX_VALUE || length > Short.MAX_VALUE) {
            throw new IllegalArgumentException("Schematic dimensions exceed short limit: " + width + "x" + height + "x" + length);
        }
        long volumeLong = bounds.volume();
        if (volumeLong > NbtIo.MAX_ARRAY_LENGTH) {
            throw new IllegalArgumentException("Schematic volume exceeds max array length: " + volumeLong);
        }
        int volume = (int) volumeLong;

        int minX = bounds.min().x();
        int minY = bounds.min().y();
        int minZ = bounds.min().z();
        LinkedHashMap<String, Integer> palette = new LinkedHashMap<>();
        palette.put("minecraft:air", 0);
        int[] indices = new int[volume];
        Map<BlockPos3i, BlockStateSpec> blocks = blueprint.blocks();

        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    BlockStateSpec state = blocks.get(new BlockPos3i(minX + x, minY + y, minZ + z));
                    int flatIdx = (y * length + z) * width + x;
                    if (state == null) {
                        indices[flatIdx] = 0;
                    } else {
                        String canonical = canonicalWithNamespace(state);
                        indices[flatIdx] = palette.computeIfAbsent(canonical, k -> palette.size());
                    }
                }
            }
        }

        Map<String, NbtTag> paletteEntries = new LinkedHashMap<>(palette.size());
        for (Map.Entry<String, Integer> entry : palette.entrySet()) {
            paletteEntries.put(entry.getKey(), new IntTag(entry.getValue()));
        }
        CompoundTag paletteTag = new CompoundTag(paletteEntries);
        ByteArrayTag dataTag = new ByteArrayTag(VarIntCodec.encode(indices));
        IntArrayTag offsetTag = new IntArrayTag(new int[]{minX, minY, minZ});

        Map<String, NbtTag> metadataEntries = new LinkedHashMap<>();
        metadataEntries.put("Name", new StringTag(blueprint.name()));
        metadataEntries.put("Mine3DId", new StringTag(blueprint.id()));
        CompoundTag metadataTag = new CompoundTag(metadataEntries);

        CompoundTag root;
        if (version == 2) {
            Map<String, NbtTag> schem = new LinkedHashMap<>();
            schem.put("Version", new IntTag(2));
            schem.put("DataVersion", new IntTag(dataVersion));
            schem.put("Width", new ShortTag((short) width));
            schem.put("Height", new ShortTag((short) height));
            schem.put("Length", new ShortTag((short) length));
            schem.put("Offset", offsetTag);
            schem.put("PaletteMax", new IntTag(palette.size()));
            schem.put("Palette", paletteTag);
            schem.put("BlockData", dataTag);
            schem.put("Metadata", metadataTag);
            root = new CompoundTag(schem);
        } else {
            Map<String, NbtTag> blocksSection = new LinkedHashMap<>();
            blocksSection.put("Palette", paletteTag);
            blocksSection.put("Data", dataTag);

            Map<String, NbtTag> schem = new LinkedHashMap<>();
            schem.put("Version", new IntTag(3));
            schem.put("DataVersion", new IntTag(dataVersion));
            schem.put("Width", new ShortTag((short) width));
            schem.put("Height", new ShortTag((short) height));
            schem.put("Length", new ShortTag((short) length));
            schem.put("Offset", offsetTag);
            schem.put("Metadata", metadataTag);
            schem.put("Blocks", new CompoundTag(blocksSection));
            root = new CompoundTag(Map.of("Schematic", new CompoundTag(schem)));
        }

        try {
            return NbtIo.encodeGzip("", root);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to encode Sponge schematic v" + version, e);
        }
    }

    @Override
    public Blueprint decode(byte[] data) {
        NamedCompound named = readNbt(data);
        CompoundTag root = named.tag();
        if (version == 2) {
            return decodeV2Compound(root);
        }
        CompoundTag inner = root.contains("Schematic") && root.entries().get("Schematic") instanceof CompoundTag nested
            ? nested
            : root;
        return decodeV3Compound(inner);
    }

    private static Blueprint decodeV2Compound(CompoundTag schem) {
        return decodeBody(
            schem,
            schem.getCompound("Palette"),
            schem.getByteArray("BlockData"),
            2
        );
    }

    private static Blueprint decodeV3Compound(CompoundTag schem) {
        CompoundTag blocksSection = schem.getCompound("Blocks");
        return decodeBody(
            schem,
            blocksSection.getCompound("Palette"),
            blocksSection.getByteArray("Data"),
            3
        );
    }

    private static Blueprint decodeBody(
        CompoundTag schem,
        CompoundTag paletteTag,
        byte[] rawBlockData,
        int expectedVersion
    ) {
        int foundVersion = schem.getInt("Version");
        if (foundVersion != expectedVersion) {
            throw new IllegalArgumentException(
                "Expected Sponge schematic version " + expectedVersion + ", got " + foundVersion
            );
        }
        int width = schem.getShort("Width");
        int height = schem.getShort("Height");
        int length = schem.getShort("Length");
        if (width <= 0 || height <= 0 || length <= 0) {
            throw new IllegalArgumentException("Invalid schematic dimensions: " + width + "x" + height + "x" + length);
        }
        long volumeLong = (long) width * height * length;
        if (volumeLong > NbtIo.MAX_ARRAY_LENGTH) {
            throw new IllegalArgumentException("Schematic volume exceeds max array length: " + volumeLong);
        }
        int volume = (int) volumeLong;

        int offsetX = 0;
        int offsetY = 0;
        int offsetZ = 0;
        if (schem.contains("Offset")) {
            int[] offset = schem.getIntArray("Offset");
            if (offset.length != 3) {
                throw new IllegalArgumentException("Offset array must have length 3, got " + offset.length);
            }
            offsetX = offset[0];
            offsetY = offset[1];
            offsetZ = offset[2];
        }

        if (paletteTag.size() == 0) {
            throw new IllegalArgumentException("Schematic palette must not be empty");
        }
        if (schem.contains("PaletteMax") && schem.getInt("PaletteMax") != paletteTag.size()) {
            throw new IllegalArgumentException("PaletteMax does not match Palette entry count");
        }

        Map<Integer, BlockStateSpec> byIndex = new HashMap<>(paletteTag.size());
        for (Map.Entry<String, NbtTag> entry : paletteTag.entries().entrySet()) {
            if (!(entry.getValue() instanceof IntTag intTag)) {
                throw new IllegalArgumentException("Palette entry must be IntTag: " + entry.getKey());
            }
            int idx = intTag.value();
            if (idx < 0) {
                throw new IllegalArgumentException("Palette index must be non-negative: " + idx);
            }
            BlockStateSpec spec = BlockStateSpec.parseCanonical(entry.getKey());
            if (byIndex.put(idx, spec) != null) {
                throw new IllegalArgumentException("Duplicate palette index: " + idx);
            }
        }

        int[] indices = VarIntCodec.decode(rawBlockData, volume);
        Map<BlockPos3i, BlockStateSpec> blocks = new LinkedHashMap<>();
        int lowestY = Integer.MAX_VALUE;
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    int palIdx = indices[(y * length + z) * width + x];
                    BlockStateSpec state = byIndex.get(palIdx);
                    if (state == null) {
                        throw new IllegalArgumentException("Unknown palette index in block data: " + palIdx);
                    }
                    if (!state.isAir()) {
                        int wy = offsetY + y;
                        blocks.put(new BlockPos3i(offsetX + x, wy, offsetZ + z), state);
                        if (wy < lowestY) {
                            lowestY = wy;
                        }
                    }
                }
            }
        }

        List<BlockPos3i> supportAnchors = new ArrayList<>();
        if (!blocks.isEmpty()) {
            for (BlockPos3i pos : blocks.keySet()) {
                if (pos.y() == lowestY) {
                    supportAnchors.add(pos);
                }
            }
            supportAnchors.sort(Blueprint.POS_ORDER);
        }

        BoundingBox3i bounds = new BoundingBox3i(
            new BlockPos3i(offsetX, offsetY, offsetZ),
            new BlockPos3i(offsetX + width - 1, offsetY + height - 1, offsetZ + length - 1)
        );

        String name = "Schematic";
        String id = null;
        if (schem.contains("Metadata")) {
            CompoundTag metadata = schem.getCompound("Metadata");
            if (metadata.contains("Name")) {
                String rawName = metadata.getString("Name");
                if (!rawName.isBlank()) {
                    name = rawName;
                }
            }
            if (metadata.contains("Mine3DId")) {
                String rawId = metadata.getString("Mine3DId");
                if (!rawId.isBlank()) {
                    id = rawId;
                }
            }
        }
        if (id == null) {
            id = sanitizeId(name);
        }
        return new Blueprint(id, name, bounds, blocks, supportAnchors);
    }

    private static NamedCompound readNbt(byte[] data) {
        Objects.requireNonNull(data, "data");
        try {
            return NbtIo.decodeGzip(data);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to decode Sponge schematic NBT", e);
        }
    }

    private static String canonicalWithNamespace(BlockStateSpec state) {
        String canonical = state.toCanonicalString();
        return state.blockId().indexOf(':') >= 0 ? canonical : "minecraft:" + canonical;
    }

    private static String sanitizeId(String name) {
        String lowered = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-").replaceAll("^-+|-+$", "");
        return lowered.isEmpty() ? "schem" : lowered;
    }
}
