package dev.mine3d.builder.litematic;

import dev.mine3d.builder.BlockStateSpec;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.BlueprintCodec;
import dev.mine3d.builder.BoundingBox3i;
import dev.mine3d.builder.nbt.CompoundTag;
import dev.mine3d.builder.nbt.IntTag;
import dev.mine3d.builder.nbt.ListTag;
import dev.mine3d.builder.nbt.LongArrayTag;
import dev.mine3d.builder.nbt.LongTag;
import dev.mine3d.builder.nbt.NamedCompound;
import dev.mine3d.builder.nbt.NbtIo;
import dev.mine3d.builder.nbt.NbtTag;
import dev.mine3d.builder.nbt.StringTag;
import dev.mine3d.spatial.BlockPos3i;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class LitematicCodec implements BlueprintCodec {
    public static final int DEFAULT_DATA_VERSION = 4325;
    public static final int FORMAT_VERSION = 6;
    public static final int SUB_VERSION = 1;

    @Override
    public String formatId() {
        return "litematic";
    }

    @Override
    public byte[] encode(Blueprint blueprint) {
        Objects.requireNonNull(blueprint, "blueprint");
        BoundingBox3i bounds = blueprint.bounds();
        int sizeX = bounds.sizeX();
        int sizeY = bounds.sizeY();
        int sizeZ = bounds.sizeZ();
        long volumeLong = bounds.volume();
        if (volumeLong > NbtIo.MAX_ARRAY_LENGTH) {
            throw new IllegalArgumentException("Litematic volume exceeds max array length: " + volumeLong);
        }
        int volume = (int) volumeLong;

        int minX = bounds.min().x();
        int minY = bounds.min().y();
        int minZ = bounds.min().z();
        LinkedHashMap<BlockStateSpec, Integer> palette = new LinkedHashMap<>();
        palette.put(BlockStateSpec.of("minecraft:air"), 0);
        int[] indices = new int[volume];
        Map<BlockPos3i, BlockStateSpec> blocks = blueprint.blocks();
        int nonAirCount = 0;

        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    BlockStateSpec state = blocks.get(new BlockPos3i(minX + x, minY + y, minZ + z));
                    int flatIdx = (y * sizeZ + z) * sizeX + x;
                    if (state == null || state.isAir()) {
                        indices[flatIdx] = 0;
                    } else {
                        BlockStateSpec normalized = normalizeNamespace(state);
                        indices[flatIdx] = palette.computeIfAbsent(normalized, k -> palette.size());
                        nonAirCount++;
                    }
                }
            }
        }

        List<NbtTag> paletteEntries = new ArrayList<>(palette.size());
        for (BlockStateSpec spec : palette.keySet()) {
            paletteEntries.add(encodePaletteEntry(spec));
        }
        int bitsPerEntry = BitPackedLongArray.bitsPerEntry(palette.size());
        long[] packed = BitPackedLongArray.pack(indices, bitsPerEntry);

        Map<String, NbtTag> region = new LinkedHashMap<>();
        region.put("Position", xyzCompound(minX, minY, minZ));
        region.put("Size", xyzCompound(sizeX, sizeY, sizeZ));
        region.put("BlockStatePalette", new ListTag(NbtTag.TAG_COMPOUND, paletteEntries));
        region.put("BlockStates", new LongArrayTag(packed));
        region.put("Entities", new ListTag(NbtTag.TAG_COMPOUND, List.of()));
        region.put("TileEntities", new ListTag(NbtTag.TAG_COMPOUND, List.of()));
        region.put("PendingBlockTicks", new ListTag(NbtTag.TAG_COMPOUND, List.of()));
        region.put("PendingFluidTicks", new ListTag(NbtTag.TAG_COMPOUND, List.of()));

        long now = System.currentTimeMillis();
        Map<String, NbtTag> metadata = new LinkedHashMap<>();
        metadata.put("Name", new StringTag(blueprint.name()));
        metadata.put("Author", new StringTag("Mine3D"));
        metadata.put("Description", new StringTag(blueprint.id()));
        metadata.put("RegionCount", new IntTag(1));
        metadata.put("TotalBlocks", new IntTag(nonAirCount));
        metadata.put("TotalVolume", new IntTag(volume));
        metadata.put("EnclosingSize", xyzCompound(sizeX, sizeY, sizeZ));
        metadata.put("TimeCreated", new LongTag(now));
        metadata.put("TimeModified", new LongTag(now));

        String regionName = blueprint.name().isBlank() ? "main" : blueprint.name();
        Map<String, NbtTag> root = new LinkedHashMap<>();
        root.put("Version", new IntTag(FORMAT_VERSION));
        root.put("SubVersion", new IntTag(SUB_VERSION));
        root.put("MinecraftDataVersion", new IntTag(DEFAULT_DATA_VERSION));
        root.put("Metadata", new CompoundTag(metadata));
        root.put("Regions", new CompoundTag(Map.of(regionName, new CompoundTag(region))));

        try {
            return NbtIo.encodeGzip("", new CompoundTag(root));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to encode litematic NBT", e);
        }
    }

    @Override
    public Blueprint decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        NamedCompound named;
        try {
            named = NbtIo.decodeGzip(data);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to decode litematic NBT", e);
        }
        CompoundTag root = named.tag();
        CompoundTag regions = root.getCompound("Regions");
        if (regions.size() == 0) {
            throw new IllegalArgumentException("Litematic Regions compound must not be empty");
        }

        int encMinX = Integer.MAX_VALUE;
        int encMinY = Integer.MAX_VALUE;
        int encMinZ = Integer.MAX_VALUE;
        int encMaxX = Integer.MIN_VALUE;
        int encMaxY = Integer.MIN_VALUE;
        int encMaxZ = Integer.MIN_VALUE;
        int lowestY = Integer.MAX_VALUE;
        Map<BlockPos3i, BlockStateSpec> merged = new LinkedHashMap<>();

        for (Map.Entry<String, NbtTag> entry : regions.entries().entrySet()) {
            if (!(entry.getValue() instanceof CompoundTag region)) {
                throw new IllegalArgumentException("Litematic region '" + entry.getKey() + "' must be CompoundTag");
            }
            CompoundTag posTag = region.getCompound("Position");
            CompoundTag sizeTag = region.getCompound("Size");
            int px = posTag.getInt("x");
            int py = posTag.getInt("y");
            int pz = posTag.getInt("z");
            int sx = sizeTag.getInt("x");
            int sy = sizeTag.getInt("y");
            int sz = sizeTag.getInt("z");

            long absXLong = Math.abs((long) sx);
            long absYLong = Math.abs((long) sy);
            long absZLong = Math.abs((long) sz);
            if (absXLong <= 0 || absYLong <= 0 || absZLong <= 0) {
                throw new IllegalArgumentException("Invalid litematic region size: " + sx + "x" + sy + "x" + sz);
            }
            if (absXLong > NbtIo.MAX_ARRAY_LENGTH || absYLong > NbtIo.MAX_ARRAY_LENGTH || absZLong > NbtIo.MAX_ARRAY_LENGTH) {
                throw new IllegalArgumentException("Litematic region dimension exceeds max array length");
            }
            long volumeLong = absXLong * absYLong * absZLong;
            if (volumeLong > NbtIo.MAX_ARRAY_LENGTH) {
                throw new IllegalArgumentException("Litematic region volume exceeds max array length: " + volumeLong);
            }
            int absX = (int) absXLong;
            int absY = (int) absYLong;
            int absZ = (int) absZLong;

            int minX = sx >= 0 ? px : px + sx + 1;
            int minY = sy >= 0 ? py : py + sy + 1;
            int minZ = sz >= 0 ? pz : pz + sz + 1;
            int maxX = minX + absX - 1;
            int maxY = minY + absY - 1;
            int maxZ = minZ + absZ - 1;

            encMinX = Math.min(encMinX, minX);
            encMinY = Math.min(encMinY, minY);
            encMinZ = Math.min(encMinZ, minZ);
            encMaxX = Math.max(encMaxX, maxX);
            encMaxY = Math.max(encMaxY, maxY);
            encMaxZ = Math.max(encMaxZ, maxZ);

            ListTag paletteTag = region.getList("BlockStatePalette");
            if (paletteTag.elementType() != NbtTag.TAG_COMPOUND || paletteTag.elements().isEmpty()) {
                throw new IllegalArgumentException("Litematic BlockStatePalette must be a non-empty compound list");
            }
            List<BlockStateSpec> palette = new ArrayList<>(paletteTag.elements().size());
            for (NbtTag elem : paletteTag.elements()) {
                palette.add(decodePaletteEntry((CompoundTag) elem));
            }

            int bitsPerEntry = BitPackedLongArray.bitsPerEntry(palette.size());
            int[] indices = BitPackedLongArray.unpack(region.getLongArray("BlockStates"), (int) volumeLong, bitsPerEntry);

            for (int y = 0; y < absY; y++) {
                for (int z = 0; z < absZ; z++) {
                    for (int x = 0; x < absX; x++) {
                        int palIdx = indices[(y * absZ + z) * absX + x];
                        if (palIdx < 0 || palIdx >= palette.size()) {
                            throw new IllegalArgumentException("Palette index out of range: " + palIdx);
                        }
                        BlockStateSpec state = palette.get(palIdx);
                        if (!state.isAir()) {
                            int wy = minY + y;
                            merged.put(new BlockPos3i(minX + x, wy, minZ + z), state);
                            if (wy < lowestY) {
                                lowestY = wy;
                            }
                        }
                    }
                }
            }
        }

        List<BlockPos3i> supportAnchors = new ArrayList<>();
        if (!merged.isEmpty()) {
            for (BlockPos3i pos : merged.keySet()) {
                if (pos.y() == lowestY) {
                    supportAnchors.add(pos);
                }
            }
            supportAnchors.sort(Blueprint.POS_ORDER);
        }

        String name = null;
        String id = null;
        if (root.contains("Metadata") && root.entries().get("Metadata") instanceof CompoundTag metadata) {
            if (metadata.contains("Name")) {
                String rawName = metadata.getString("Name");
                if (!rawName.isBlank()) {
                    name = rawName;
                }
            }
            if (metadata.contains("Description")) {
                String rawDesc = metadata.getString("Description");
                if (!rawDesc.isBlank()) {
                    id = rawDesc;
                }
            }
        }
        if (id == null) {
            id = name != null ? sanitizeId(name) : "litematic-import";
        }
        if (name == null) {
            name = id;
        }

        BoundingBox3i bounds = new BoundingBox3i(
            new BlockPos3i(encMinX, encMinY, encMinZ),
            new BlockPos3i(encMaxX, encMaxY, encMaxZ)
        );
        return new Blueprint(id, name, bounds, merged, supportAnchors);
    }

    private static CompoundTag xyzCompound(int x, int y, int z) {
        Map<String, NbtTag> coords = new LinkedHashMap<>(3);
        coords.put("x", new IntTag(x));
        coords.put("y", new IntTag(y));
        coords.put("z", new IntTag(z));
        return new CompoundTag(coords);
    }

    private static CompoundTag encodePaletteEntry(BlockStateSpec spec) {
        Map<String, NbtTag> entry = new LinkedHashMap<>();
        entry.put("Name", new StringTag(spec.blockId()));
        if (!spec.properties().isEmpty()) {
            Map<String, NbtTag> props = new LinkedHashMap<>(spec.properties().size());
            for (Map.Entry<String, String> prop : spec.properties().entrySet()) {
                props.put(prop.getKey(), new StringTag(prop.getValue()));
            }
            entry.put("Properties", new CompoundTag(props));
        }
        return new CompoundTag(entry);
    }

    private static BlockStateSpec decodePaletteEntry(CompoundTag entry) {
        String rawName = entry.getString("Name");
        String blockId = rawName.indexOf(':') >= 0 ? rawName : "minecraft:" + rawName;
        if (!entry.contains("Properties")) {
            return BlockStateSpec.of(blockId);
        }
        CompoundTag propsTag = entry.getCompound("Properties");
        TreeMap<String, String> props = new TreeMap<>();
        for (Map.Entry<String, NbtTag> prop : propsTag.entries().entrySet()) {
            if (!(prop.getValue() instanceof StringTag valueTag)) {
                throw new IllegalArgumentException("Litematic property '" + prop.getKey() + "' must be StringTag");
            }
            props.put(prop.getKey(), valueTag.value());
        }
        return BlockStateSpec.of(blockId, props);
    }

    private static BlockStateSpec normalizeNamespace(BlockStateSpec state) {
        return state.blockId().indexOf(':') >= 0
            ? state
            : state.withBlockId("minecraft:" + state.blockId());
    }

    private static String sanitizeId(String name) {
        String lowered = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-").replaceAll("^-+|-+$", "");
        return lowered.isEmpty() ? "litematic-import" : lowered;
    }
}
