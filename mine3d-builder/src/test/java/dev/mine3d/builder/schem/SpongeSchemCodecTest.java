package dev.mine3d.builder.schem;

import dev.mine3d.builder.BlockStateSpec;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.BoundingBox3i;
import dev.mine3d.builder.CastleMacro;
import dev.mine3d.builder.CastleSpec;
import dev.mine3d.builder.nbt.CompoundTag;
import dev.mine3d.builder.nbt.IntTag;
import dev.mine3d.builder.nbt.NamedCompound;
import dev.mine3d.builder.nbt.NbtIo;
import dev.mine3d.builder.nbt.NbtTag;
import dev.mine3d.spatial.BlockPos3i;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpongeSchemCodecTest {
    @Test
    void blockStateSpecParseCanonicalValidAndMalformed() {
        BlockStateSpec bare = BlockStateSpec.parseCanonical("oak_planks");
        assertEquals("minecraft:oak_planks", bare.blockId());
        assertTrue(bare.properties().isEmpty());

        BlockStateSpec ns = BlockStateSpec.parseCanonical("minecraft:oak_planks");
        assertEquals("minecraft:oak_planks", ns.toCanonicalString());

        BlockStateSpec stairs = BlockStateSpec.parseCanonical("minecraft:oak_stairs[half=bottom,facing=north]");
        assertEquals("minecraft:oak_stairs[facing=north,half=bottom]", stairs.toCanonicalString());

        for (String bad : new String[]{
            null,
            "",
            "   ",
            "minecraft:oak_planks[]",
            "minecraft:oak_planks[facing=north",
            "minecraft:oak_planksfacing=north]",
            "minecraft:oak_planks[=north]",
            "minecraft:oak_planks[facing=]",
            "minecraft:oak_planks[facing]",
            "minecraft:oak_planks[facing=north,facing=south]"
        }) {
            assertThrows(IllegalArgumentException.class, () -> BlockStateSpec.parseCanonical(bad), "Should reject: " + bad);
        }
    }

    @Test
    void varIntCodecEncodesDecodesAndValidatesErrors() {
        int[] values = {0, 127, 128, 300, 16384};
        byte[] encoded = VarIntCodec.encode(values);
        assertArrayEquals(
            new byte[]{0x00, 0x7F, (byte) 0x80, 0x01, (byte) 0xAC, 0x02, (byte) 0x80, (byte) 0x80, 0x01},
            encoded
        );
        assertArrayEquals(values, VarIntCodec.decode(encoded, values.length));

        assertThrows(IllegalArgumentException.class, () -> VarIntCodec.encode(new int[]{-1}));
        assertThrows(IllegalArgumentException.class, () -> VarIntCodec.decode(new byte[]{(byte) 0x80}, 1));
        assertThrows(
            IllegalArgumentException.class,
            () -> VarIntCodec.decode(new byte[]{(byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, 0x01}, 1)
        );
        assertThrows(IllegalArgumentException.class, () -> VarIntCodec.decode(encoded, values.length + 1));
        assertThrows(IllegalArgumentException.class, () -> VarIntCodec.decode(encoded, values.length - 1));
    }

    @Test
    void castleAndDirectionalBlocksRoundTripV2AndV3WithAutoDetect() {
        Blueprint castle = CastleMacro.generate(new CastleSpec("medieval", 13, 13, 4, 4, 2, Map.of()));
        SpongeSchemCodec v2 = SpongeSchemCodec.v2();
        SpongeSchemCodec v3 = SpongeSchemCodec.v3();
        assertEquals("schem_v2", v2.formatId());
        assertEquals("schem_v3", v3.formatId());

        byte[] bytesV2 = v2.encode(castle);
        byte[] bytesV3 = v3.encode(castle);
        assertEquals(castle, v2.decode(bytesV2));
        assertEquals(castle, v3.decode(bytesV3));
        assertEquals(castle, SpongeSchemCodec.decodeAuto(bytesV2));
        assertEquals(castle, SpongeSchemCodec.decodeAuto(bytesV3));

        Map<BlockPos3i, BlockStateSpec> blocks = new LinkedHashMap<>();
        blocks.put(new BlockPos3i(10, 64, -5), BlockStateSpec.parseCanonical("minecraft:oak_stairs[facing=east,half=top]"));
        blocks.put(new BlockPos3i(11, 64, -5), BlockStateSpec.parseCanonical("minecraft:oak_door[facing=north,half=lower]"));
        blocks.put(new BlockPos3i(11, 65, -5), BlockStateSpec.parseCanonical("minecraft:oak_door[facing=north,half=upper]"));
        blocks.put(new BlockPos3i(12, 64, -5), BlockStateSpec.parseCanonical("minecraft:red_bed[facing=south,part=foot]"));
        blocks.put(new BlockPos3i(12, 64, -4), BlockStateSpec.parseCanonical("minecraft:red_bed[facing=south,part=head]"));
        blocks.put(new BlockPos3i(13, 64, -5), BlockStateSpec.parseCanonical("minecraft:oak_log[axis=x]"));

        Blueprint special = new Blueprint(
            "special-1",
            "Special Blocks",
            BoundingBox3i.fromPositions(blocks.keySet()),
            blocks,
            List.of(
                new BlockPos3i(10, 64, -5),
                new BlockPos3i(11, 64, -5),
                new BlockPos3i(12, 64, -5),
                new BlockPos3i(12, 64, -4),
                new BlockPos3i(13, 64, -5)
            )
        );

        assertEquals(special, SpongeSchemCodec.decodeAuto(v2.encode(special)));
        assertEquals(special, SpongeSchemCodec.decodeAuto(v3.encode(special)));
    }

    @Test
    void largePaletteOver128UsesMultiByteVarIntsAndExactYzxOrdering() throws IOException {
        int width = 5;
        int height = 6;
        int length = 5;
        Map<BlockPos3i, BlockStateSpec> blocks = new LinkedHashMap<>();
        int count = 0;
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    blocks.put(
                        new BlockPos3i(x, y, z),
                        BlockStateSpec.parseCanonical("minecraft:oak_sign[rotation=" + (count % 16) + ",waterlogged=false]")
                            .withBlockId("mine3d:block_" + count)
                    );
                    count++;
                }
            }
        }
        assertEquals(150, blocks.size());

        List<BlockPos3i> anchors = blocks.keySet().stream().filter(p -> p.y() == 0).sorted(Blueprint.POS_ORDER).toList();
        Blueprint bp = new Blueprint(
            "palette-150",
            "Palette 150",
            new BoundingBox3i(new BlockPos3i(0, 0, 0), new BlockPos3i(width - 1, height - 1, length - 1)),
            blocks,
            anchors
        );

        byte[] encodedV2 = SpongeSchemCodec.v2().encode(bp);
        NamedCompound nbtV2 = NbtIo.decodeGzip(encodedV2);
        assertEquals(2, nbtV2.tag().getInt("Version"));
        assertEquals(151, nbtV2.tag().getInt("PaletteMax"));
        CompoundTag paletteV2 = nbtV2.tag().getCompound("Palette");
        assertEquals(0, paletteV2.getInt("minecraft:air"));
        byte[] blockDataV2 = nbtV2.tag().getByteArray("BlockData");
        assertTrue(blockDataV2.length > width * height * length);
        int[] decodedIndices = VarIntCodec.decode(blockDataV2, width * height * length);
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    int flatIdx = (y * length + z) * width + x;
                    String expected = blocks.get(new BlockPos3i(x, y, z)).toCanonicalString();
                    NbtTag paletteIdx = paletteV2.entries().get(expected);
                    assertEquals(((IntTag) paletteIdx).value(), decodedIndices[flatIdx]);
                }
            }
        }
        assertEquals(bp, SpongeSchemCodec.v2().decode(encodedV2));

        byte[] encodedV3 = SpongeSchemCodec.v3().encode(bp);
        NamedCompound nbtV3 = NbtIo.decodeGzip(encodedV3);
        CompoundTag inner = nbtV3.tag().getCompound("Schematic");
        assertEquals(3, inner.getInt("Version"));
        CompoundTag blocksComp = inner.getCompound("Blocks");
        assertTrue(blocksComp.getByteArray("Data").length > width * height * length);
        assertEquals(bp, SpongeSchemCodec.v3().decode(encodedV3));
    }
}
