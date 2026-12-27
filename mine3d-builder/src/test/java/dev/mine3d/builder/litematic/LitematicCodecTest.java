package dev.mine3d.builder.litematic;

import dev.mine3d.builder.BlockStateSpec;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.BoundingBox3i;
import dev.mine3d.builder.CastleMacro;
import dev.mine3d.builder.CastleSpec;
import dev.mine3d.builder.HouseMacro;
import dev.mine3d.builder.HouseSpec;
import dev.mine3d.builder.SchematicFileStore;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LitematicCodecTest {
    @TempDir
    Path tempDir;

    @Test
    void bitPackedLongArrayCovers2To5BitsCrossLongBoundariesAndValidation() {
        assertEquals(2, BitPackedLongArray.bitsPerEntry(1));
        assertEquals(2, BitPackedLongArray.bitsPerEntry(4));
        assertEquals(3, BitPackedLongArray.bitsPerEntry(5));
        assertEquals(3, BitPackedLongArray.bitsPerEntry(8));
        assertEquals(4, BitPackedLongArray.bitsPerEntry(9));
        assertEquals(4, BitPackedLongArray.bitsPerEntry(16));
        assertEquals(5, BitPackedLongArray.bitsPerEntry(17));
        assertEquals(5, BitPackedLongArray.bitsPerEntry(32));

        int[] twoBit = {0, 3, 1, 2, 3, 0, 2, 1, 3, 3, 1, 0, 2, 2, 1, 3, 0, 1, 2, 3, 1, 2, 3, 0, 1, 2, 3, 0, 1, 2, 3, 0, 2};
        long[] packed2 = BitPackedLongArray.pack(twoBit, 2);
        assertEquals(2, packed2.length);
        assertArrayEquals(twoBit, BitPackedLongArray.unpack(packed2, twoBit.length, 2));

        // 3-bit packing spans the 64-bit boundary at index 21 (bit 63..65).
        int[] threeBit = new int[45];
        for (int i = 0; i < threeBit.length; i++) {
            threeBit[i] = i % 8;
        }
        threeBit[21] = 0b101;
        threeBit[22] = 0b110;
        long[] packed3 = BitPackedLongArray.pack(threeBit, 3);
        assertEquals(3, packed3.length);
        assertEquals(1L, packed3[0] >>> 63);
        assertEquals(0b10L, packed3[1] & 0b11L);
        assertArrayEquals(threeBit, BitPackedLongArray.unpack(packed3, threeBit.length, 3));

        int[] fourBit = new int[35];
        for (int i = 0; i < fourBit.length; i++) {
            fourBit[i] = (i * 7 + 3) % 16;
        }
        long[] packed4 = BitPackedLongArray.pack(fourBit, 4);
        assertEquals(3, packed4.length);
        assertArrayEquals(fourBit, BitPackedLongArray.unpack(packed4, fourBit.length, 4));

        // 5-bit packing (> 16-entry palette, 20 entries) crosses multiple 64-bit boundaries.
        int[] fiveBit = new int[40];
        for (int i = 0; i < fiveBit.length; i++) {
            fiveBit[i] = i % 20;
        }
        long[] packed5 = BitPackedLongArray.pack(fiveBit, 5);
        assertEquals(4, packed5.length);
        assertArrayEquals(fiveBit, BitPackedLongArray.unpack(packed5, fiveBit.length, 5));

        assertEquals(0, BitPackedLongArray.pack(new int[0], 2).length);
        assertEquals(0, BitPackedLongArray.unpack(new long[0], 0, 2).length);

        assertThrows(IllegalArgumentException.class, () -> BitPackedLongArray.pack(new int[]{0}, 1));
        assertThrows(IllegalArgumentException.class, () -> BitPackedLongArray.pack(new int[]{0}, 33));
        assertThrows(IllegalArgumentException.class, () -> BitPackedLongArray.pack(new int[]{-1}, 2));
        assertThrows(IllegalArgumentException.class, () -> BitPackedLongArray.pack(new int[]{4}, 2));
        assertThrows(IllegalArgumentException.class, () -> BitPackedLongArray.pack(new int[]{8}, 3));
        assertThrows(IllegalArgumentException.class, () -> BitPackedLongArray.unpack(new long[1], 22, 3));
        assertThrows(IllegalArgumentException.class, () -> BitPackedLongArray.unpack(new long[1], 1, 1));
    }

    @Test
    void roundTripsHouseAndCastleAndMatchesLitematicSchema() throws IOException {
        LitematicCodec codec = new LitematicCodec();
        assertEquals("litematic", codec.formatId());

        Blueprint house = HouseMacro.generate(new HouseSpec(7, 7, 4, 3, Map.of()));
        byte[] houseBytes = codec.encode(house);
        NamedCompound houseNbt = NbtIo.decodeGzip(houseBytes);
        CompoundTag root = houseNbt.tag();
        assertEquals(6, root.getInt("Version"));
        assertEquals(1, root.getInt("SubVersion"));
        assertEquals(4325, root.getInt("MinecraftDataVersion"));

        CompoundTag metadata = root.getCompound("Metadata");
        assertEquals(house.name(), metadata.getString("Name"));
        assertEquals("Mine3D", metadata.getString("Author"));
        assertEquals(house.id(), metadata.getString("Description"));
        assertEquals(1, metadata.getInt("RegionCount"));
        assertEquals(house.blocks().size(), metadata.getInt("TotalBlocks"));
        assertEquals((int) house.bounds().volume(), metadata.getInt("TotalVolume"));
        assertTrue(metadata.entries().get("TimeCreated") instanceof LongTag);
        assertTrue(metadata.entries().get("TimeModified") instanceof LongTag);

        CompoundTag regions = root.getCompound("Regions");
        CompoundTag region = regions.getCompound(house.name());
        ListTag palette = (ListTag) region.entries().get("BlockStatePalette");
        assertEquals(NbtTag.TAG_COMPOUND, palette.elementType());
        CompoundTag airEntry = (CompoundTag) palette.elements().getFirst();
        assertEquals("minecraft:air", airEntry.getString("Name"));
        assertTrue(region.entries().get("BlockStates") instanceof LongArrayTag);

        assertEquals(house, codec.decode(houseBytes));

        Blueprint castle = CastleMacro.generate(new CastleSpec("medieval", 13, 13, 4, 4, 2, Map.of()));
        byte[] castleBytes = codec.encode(castle);
        assertEquals(castle, codec.decode(castleBytes));
    }

    @Test
    void decodesMultiRegionWithNegativeSizeAndProperties() throws IOException {
        // Region A: Position=(10,64,5), Size=(-3,2,-2) -> X in [8..10], Y in [64..65], Z in [4..5]
        List<NbtTag> paletteA = List.of(
            paletteEntry("minecraft:air", Map.of()),
            paletteEntry("minecraft:oak_stairs", Map.of("facing", "east", "half", "top")),
            paletteEntry("minecraft:oak_door", Map.of("facing", "north", "half", "lower"))
        );
        int[] indicesA = new int[3 * 2 * 2];
        // (minX+0=8, minY+0=64, minZ+0=4) -> flat 0
        indicesA[(0 * 2 + 0) * 3 + 0] = 1;
        // (minX+2=10, minY+1=65, minZ+1=5) -> flat (1*2+1)*3+2 = 11
        indicesA[(1 * 2 + 1) * 3 + 2] = 2;

        CompoundTag regionA = new CompoundTag(Map.of(
            "Position", xyz(10, 64, 5),
            "Size", xyz(-3, 2, -2),
            "BlockStatePalette", new ListTag(NbtTag.TAG_COMPOUND, paletteA),
            "BlockStates", new LongArrayTag(BitPackedLongArray.pack(indicesA, BitPackedLongArray.bitsPerEntry(paletteA.size()))),
            "Entities", new ListTag(NbtTag.TAG_END, List.of()),
            "TileEntities", new ListTag(NbtTag.TAG_COMPOUND, List.of()),
            "PendingBlockTicks", new ListTag(NbtTag.TAG_COMPOUND, List.of()),
            "PendingFluidTicks", new ListTag(NbtTag.TAG_COMPOUND, List.of())
        ));

        // Region B: Position=(12,63,4), Size=(2,2,1) -> X in [12..13], Y in [63..64], Z=4
        List<NbtTag> paletteB = List.of(
            paletteEntry("minecraft:air", Map.of()),
            paletteEntry("minecraft:stone_bricks", Map.of())
        );
        int[] indicesB = new int[2 * 2];
        // (12, 63, 4) -> flat 0
        indicesB[0] = 1;
        // (13, 64, 4) -> flat (1*1+0)*2+1 = 3
        indicesB[3] = 1;

        CompoundTag regionB = new CompoundTag(Map.of(
            "Position", xyz(12, 63, 4),
            "Size", xyz(2, 2, 1),
            "BlockStatePalette", new ListTag(NbtTag.TAG_COMPOUND, paletteB),
            "BlockStates", new LongArrayTag(BitPackedLongArray.pack(indicesB, BitPackedLongArray.bitsPerEntry(paletteB.size()))),
            "Entities", new ListTag(NbtTag.TAG_COMPOUND, List.of()),
            "TileEntities", new ListTag(NbtTag.TAG_COMPOUND, List.of()),
            "PendingBlockTicks", new ListTag(NbtTag.TAG_COMPOUND, List.of()),
            "PendingFluidTicks", new ListTag(NbtTag.TAG_COMPOUND, List.of())
        ));

        Map<String, NbtTag> regions = new LinkedHashMap<>();
        regions.put("west_wing", regionA);
        regions.put("east_wing", regionB);

        CompoundTag root = new CompoundTag(Map.of(
            "Version", new IntTag(6),
            "SubVersion", new IntTag(1),
            "MinecraftDataVersion", new IntTag(4325),
            "Metadata", new CompoundTag(Map.of(
                "Name", new StringTag("Twin Wings"),
                "Description", new StringTag("")
            )),
            "Regions", new CompoundTag(regions)
        ));

        byte[] bytes = NbtIo.encodeGzip("", root);
        Blueprint decoded = new LitematicCodec().decode(bytes);

        assertEquals("twin-wings", decoded.id());
        assertEquals("Twin Wings", decoded.name());
        assertEquals(new BoundingBox3i(new BlockPos3i(8, 63, 4), new BlockPos3i(13, 65, 5)), decoded.bounds());
        assertEquals(4, decoded.blocks().size());
        assertEquals(
            BlockStateSpec.parseCanonical("minecraft:oak_stairs[facing=east,half=top]"),
            decoded.blocks().get(new BlockPos3i(8, 64, 4))
        );
        assertEquals(
            BlockStateSpec.parseCanonical("minecraft:oak_door[facing=north,half=lower]"),
            decoded.blocks().get(new BlockPos3i(10, 65, 5))
        );
        assertEquals(BlockStateSpec.of("minecraft:stone_bricks"), decoded.blocks().get(new BlockPos3i(12, 63, 4)));
        assertEquals(BlockStateSpec.of("minecraft:stone_bricks"), decoded.blocks().get(new BlockPos3i(13, 64, 4)));
        assertEquals(List.of(new BlockPos3i(12, 63, 4)), decoded.supportAnchors());
    }

    @Test
    void schematicFileStoreSavesLoadsAndListsLitematicWithAutoDetect() throws IOException {
        SchematicFileStore store = new SchematicFileStore(tempDir.resolve("schematics"));
        Blueprint house = HouseMacro.generate(new HouseSpec(7, 7, 4, 3, Map.of()));

        Path explicit = store.save("cottage.litematic", "litematic", house);
        Path autoExt = store.save("tower", "litematic", house);

        assertEquals("cottage.litematic", explicit.getFileName().toString());
        assertEquals("tower.litematic", autoExt.getFileName().toString());
        assertEquals(house, store.load("cottage.litematic", "litematic"));
        assertEquals(house, store.load("cottage.litematic", "auto"));
        assertEquals(house, store.load("tower.litematic", "auto"));
        assertEquals(List.of("cottage.litematic", "tower.litematic"), store.listFiles());
        assertThrows(IllegalArgumentException.class, () -> store.save("wrong.schem", "litematic", house));
    }

    private static CompoundTag xyz(int x, int y, int z) {
        return new CompoundTag(Map.of(
            "x", new IntTag(x),
            "y", new IntTag(y),
            "z", new IntTag(z)
        ));
    }

    private static CompoundTag paletteEntry(String name, Map<String, String> properties) {
        Map<String, NbtTag> entry = new LinkedHashMap<>();
        entry.put("Name", new StringTag(name));
        if (!properties.isEmpty()) {
            Map<String, NbtTag> props = new LinkedHashMap<>();
            properties.forEach((k, v) -> props.put(k, new StringTag(v)));
            entry.put("Properties", new CompoundTag(props));
        }
        return new CompoundTag(entry);
    }
}
