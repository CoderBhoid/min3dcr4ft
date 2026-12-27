package dev.mine3d.builder.nbt;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NbtIoTest {
    @Test
    void roundTripsAllTagTypesAndPreservesCompoundOrder() throws IOException {
        assertEquals(0, NbtTag.TAG_END);

        byte[] bytes = {1, -2, 127};
        int[] ints = {10, -20, 300000};
        long[] longs = {1L, -2L, 9_000_000_000L};

        Map<String, NbtTag> nestedEntries = new LinkedHashMap<>();
        nestedEntries.put("inner", new StringTag("ok"));
        CompoundTag nested = new CompoundTag(nestedEntries);

        Map<String, NbtTag> rootEntries = new LinkedHashMap<>();
        rootEntries.put("zByte", new ByteTag((byte) -7));
        rootEntries.put("mShort", new ShortTag((short) 12345));
        rootEntries.put("aInt", new IntTag(987654));
        rootEntries.put("longVal", new LongTag(1234567890123L));
        rootEntries.put("floatVal", new FloatTag(3.5f));
        rootEntries.put("doubleVal", new DoubleTag(-12.25));
        rootEntries.put("byteArr", new ByteArrayTag(bytes));
        rootEntries.put("strVal", new StringTag("hello_nbt"));
        rootEntries.put("emptyList", new ListTag(NbtTag.TAG_END, List.of()));
        rootEntries.put("intList", new ListTag(NbtTag.TAG_INT, List.of(new IntTag(1), new IntTag(2))));
        rootEntries.put("compoundVal", nested);
        rootEntries.put("intArr", new IntArrayTag(ints));
        rootEntries.put("longArr", new LongArrayTag(longs));

        CompoundTag root = new CompoundTag(rootEntries);
        byte[] encoded = NbtIo.encodeGzip("RootName", root);
        NamedCompound decoded = NbtIo.decodeGzip(encoded);

        assertEquals("RootName", decoded.name());
        assertEquals(root, decoded.tag());
        assertEquals(
            new ArrayList<>(rootEntries.keySet()),
            new ArrayList<>(decoded.tag().entries().keySet())
        );

        CompoundTag tag = decoded.tag();
        assertEquals(13, tag.size());
        assertTrue(tag.contains("zByte"));
        assertFalse(tag.contains("missing"));
        assertEquals((byte) -7, tag.getByte("zByte"));
        assertEquals((short) 12345, tag.getShort("mShort"));
        assertEquals(987654, tag.getInt("aInt"));
        assertEquals(1234567890123L, tag.getLong("longVal"));
        assertEquals("hello_nbt", tag.getString("strVal"));
        assertArrayEquals(bytes, tag.getByteArray("byteArr"));
        assertArrayEquals(ints, tag.getIntArray("intArr"));
        assertEquals(nested, tag.getCompound("compoundVal"));
    }

    @Test
    void arrayTagsCloneDefensivelyAndListValidatesElementTypes() {
        byte[] b = {1, 2};
        ByteArrayTag bTag = new ByteArrayTag(b);
        b[0] = 99;
        assertArrayEquals(new byte[]{1, 2}, bTag.value());
        bTag.value()[1] = 88;
        assertArrayEquals(new byte[]{1, 2}, bTag.value());
        assertEquals(new ByteArrayTag(new byte[]{1, 2}), bTag);
        assertEquals(new ByteArrayTag(new byte[]{1, 2}).hashCode(), bTag.hashCode());

        int[] i = {3, 4};
        IntArrayTag iTag = new IntArrayTag(i);
        i[0] = 77;
        assertArrayEquals(new int[]{3, 4}, iTag.value());
        assertEquals(new IntArrayTag(new int[]{3, 4}), iTag);

        long[] l = {5L, 6L};
        LongArrayTag lTag = new LongArrayTag(l);
        l[0] = 55L;
        assertArrayEquals(new long[]{5L, 6L}, lTag.value());
        assertEquals(new LongArrayTag(new long[]{5L, 6L}), lTag);

        assertThrows(
            IllegalArgumentException.class,
            () -> new ListTag(NbtTag.TAG_INT, List.of(new StringTag("wrong")))
        );
    }

    @Test
    void rejectsDeepNestingAboveMaxDepth() throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(raw);
        dos.writeByte(NbtTag.TAG_COMPOUND);
        dos.writeUTF("deep");
        for (int i = 0; i <= NbtIo.MAX_DEPTH; i++) {
            dos.writeByte(NbtTag.TAG_COMPOUND);
            dos.writeUTF("n");
        }
        for (int i = 0; i <= NbtIo.MAX_DEPTH + 1; i++) {
            dos.writeByte(NbtTag.TAG_END);
        }
        dos.flush();

        byte[] gzipped = gzip(raw.toByteArray());
        assertThrows(IOException.class, () -> NbtIo.decodeGzip(gzipped));
    }

    @Test
    void rejectsTruncatedUnknownTagAndOversizedArray() throws IOException {
        CompoundTag root = new CompoundTag(Map.of("k", new StringTag("value")));
        byte[] valid = NbtIo.encodeGzip("", root);
        byte[] truncated = Arrays.copyOf(valid, valid.length - 5);
        assertThrows(IOException.class, () -> NbtIo.decodeGzip(truncated));

        ByteArrayOutputStream unknown = new ByteArrayOutputStream();
        DataOutputStream uOut = new DataOutputStream(unknown);
        uOut.writeByte(NbtTag.TAG_COMPOUND);
        uOut.writeUTF("");
        uOut.writeByte(99);
        uOut.writeUTF("bad");
        uOut.flush();
        byte[] unknownGz = gzip(unknown.toByteArray());
        assertThrows(IOException.class, () -> NbtIo.decodeGzip(unknownGz));

        ByteArrayOutputStream hugeArr = new ByteArrayOutputStream();
        DataOutputStream hOut = new DataOutputStream(hugeArr);
        hOut.writeByte(NbtTag.TAG_COMPOUND);
        hOut.writeUTF("");
        hOut.writeByte(NbtTag.TAG_BYTE_ARRAY);
        hOut.writeUTF("big");
        hOut.writeInt(NbtIo.MAX_ARRAY_LENGTH + 1);
        hOut.writeByte(NbtTag.TAG_END);
        hOut.flush();
        byte[] hugeGz = gzip(hugeArr.toByteArray());
        assertThrows(IOException.class, () -> NbtIo.decodeGzip(hugeGz));

        ByteArrayOutputStream hugeList = new ByteArrayOutputStream();
        DataOutputStream lOut = new DataOutputStream(hugeList);
        lOut.writeByte(NbtTag.TAG_COMPOUND);
        lOut.writeUTF("");
        lOut.writeByte(NbtTag.TAG_LIST);
        lOut.writeUTF("big");
        lOut.writeByte(NbtTag.TAG_INT);
        lOut.writeInt(NbtIo.MAX_LIST_LENGTH + 1);
        lOut.writeByte(NbtTag.TAG_END);
        lOut.flush();
        byte[] hugeListGz = gzip(hugeList.toByteArray());
        assertThrows(IOException.class, () -> NbtIo.decodeGzip(hugeListGz));
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(baos)) {
            gz.write(raw);
        }
        return baos.toByteArray();
    }
}
