package dev.mine3d.builder.nbt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class NbtIo {
    public static final int MAX_DEPTH = 512;
    public static final int MAX_ARRAY_LENGTH = 16 * 1024 * 1024;
    public static final int MAX_LIST_LENGTH = 4 * 1024 * 1024;

    private NbtIo() {
    }

    public static void write(DataOutput out, String rootName, CompoundTag root) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(rootName, "rootName");
        Objects.requireNonNull(root, "root");
        out.writeByte(NbtTag.TAG_COMPOUND);
        out.writeUTF(rootName);
        writeCompound(out, root, 0);
    }

    public static NamedCompound read(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        byte typeId = in.readByte();
        if (typeId != NbtTag.TAG_COMPOUND) {
            throw new IOException("Expected root TAG_COMPOUND (10), got " + typeId);
        }
        String name = in.readUTF();
        return new NamedCompound(name, readCompound(in, 0));
    }

    public static void writeGzip(OutputStream out, String rootName, CompoundTag root) throws IOException {
        Objects.requireNonNull(out, "out");
        OutputStream nonClosing = new FilterOutputStream(out) {
            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                out.write(b, off, len);
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        };
        try (GZIPOutputStream gzip = new GZIPOutputStream(nonClosing)) {
            DataOutputStream dos = new DataOutputStream(gzip);
            write(dos, rootName, root);
            dos.flush();
        }
    }

    public static NamedCompound readGzip(InputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        InputStream nonClosing = new FilterInputStream(in) {
            @Override
            public void close() {
            }
        };
        try (GZIPInputStream gzip = new GZIPInputStream(nonClosing)) {
            NamedCompound compound = read(new DataInputStream(gzip));
            if (gzip.read() != -1) {
                throw new IOException("Trailing bytes after root NBT compound");
            }
            return compound;
        }
    }

    public static byte[] encodeGzip(String rootName, CompoundTag root) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        writeGzip(baos, rootName, root);
        return baos.toByteArray();
    }

    public static NamedCompound decodeGzip(byte[] data) throws IOException {
        Objects.requireNonNull(data, "data");
        return readGzip(new ByteArrayInputStream(data));
    }

    private static void writeTag(DataOutput out, NbtTag tag, int depth) throws IOException {
        switch (tag) {
            case ByteTag b -> out.writeByte(b.value());
            case ShortTag s -> out.writeShort(s.value());
            case IntTag i -> out.writeInt(i.value());
            case LongTag l -> out.writeLong(l.value());
            case FloatTag f -> out.writeFloat(f.value());
            case DoubleTag d -> out.writeDouble(d.value());
            case ByteArrayTag ba -> {
                byte[] arr = ba.value();
                checkArrayLength(arr.length);
                out.writeInt(arr.length);
                out.write(arr);
            }
            case StringTag st -> out.writeUTF(st.value());
            case ListTag list -> {
                checkDepth(depth);
                checkListLength(list.elements().size());
                out.writeByte(list.elementType());
                out.writeInt(list.elements().size());
                for (NbtTag element : list.elements()) {
                    writeTag(out, element, depth + 1);
                }
            }
            case CompoundTag compound -> writeCompound(out, compound, depth);
            case IntArrayTag ia -> {
                int[] arr = ia.value();
                checkArrayLength(arr.length);
                out.writeInt(arr.length);
                for (int v : arr) {
                    out.writeInt(v);
                }
            }
            case LongArrayTag la -> {
                long[] arr = la.value();
                checkArrayLength(arr.length);
                out.writeInt(arr.length);
                for (long v : arr) {
                    out.writeLong(v);
                }
            }
        }
    }

    private static void writeCompound(DataOutput out, CompoundTag compound, int depth) throws IOException {
        checkDepth(depth);
        for (Map.Entry<String, NbtTag> entry : compound.entries().entrySet()) {
            NbtTag value = entry.getValue();
            out.writeByte(value.typeId());
            out.writeUTF(entry.getKey());
            writeTag(out, value, depth + 1);
        }
        out.writeByte(NbtTag.TAG_END);
    }

    private static NbtTag readTag(DataInput in, byte typeId, int depth) throws IOException {
        return switch (typeId) {
            case NbtTag.TAG_BYTE -> new ByteTag(in.readByte());
            case NbtTag.TAG_SHORT -> new ShortTag(in.readShort());
            case NbtTag.TAG_INT -> new IntTag(in.readInt());
            case NbtTag.TAG_LONG -> new LongTag(in.readLong());
            case NbtTag.TAG_FLOAT -> new FloatTag(in.readFloat());
            case NbtTag.TAG_DOUBLE -> new DoubleTag(in.readDouble());
            case NbtTag.TAG_BYTE_ARRAY -> {
                int len = in.readInt();
                checkArrayLength(len);
                byte[] bytes = new byte[len];
                in.readFully(bytes);
                yield new ByteArrayTag(bytes);
            }
            case NbtTag.TAG_STRING -> new StringTag(in.readUTF());
            case NbtTag.TAG_LIST -> {
                checkDepth(depth);
                byte elemType = in.readByte();
                if (elemType < NbtTag.TAG_END || elemType > NbtTag.TAG_LONG_ARRAY) {
                    throw new IOException("Unknown NBT list element type: " + elemType);
                }
                int len = in.readInt();
                checkListLength(len);
                if (elemType == NbtTag.TAG_END && len > 0) {
                    throw new IOException("Non-empty NBT list cannot have TAG_END element type");
                }
                List<NbtTag> elements = new ArrayList<>(len);
                for (int i = 0; i < len; i++) {
                    elements.add(readTag(in, elemType, depth + 1));
                }
                yield new ListTag(elemType, elements);
            }
            case NbtTag.TAG_COMPOUND -> readCompound(in, depth);
            case NbtTag.TAG_INT_ARRAY -> {
                int len = in.readInt();
                checkArrayLength(len);
                int[] ints = new int[len];
                for (int i = 0; i < len; i++) {
                    ints[i] = in.readInt();
                }
                yield new IntArrayTag(ints);
            }
            case NbtTag.TAG_LONG_ARRAY -> {
                int len = in.readInt();
                checkArrayLength(len);
                long[] longs = new long[len];
                for (int i = 0; i < len; i++) {
                    longs[i] = in.readLong();
                }
                yield new LongArrayTag(longs);
            }
            default -> throw new IOException("Unknown NBT tag type: " + typeId);
        };
    }

    private static CompoundTag readCompound(DataInput in, int depth) throws IOException {
        checkDepth(depth);
        Map<String, NbtTag> entries = new LinkedHashMap<>();
        while (true) {
            byte typeId = in.readByte();
            if (typeId == NbtTag.TAG_END) {
                return new CompoundTag(entries);
            }
            String key = in.readUTF();
            entries.put(key, readTag(in, typeId, depth + 1));
        }
    }

    private static void checkDepth(int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("NBT nesting depth exceeds " + MAX_DEPTH);
        }
    }

    private static void checkArrayLength(int len) throws IOException {
        if (len < 0 || len > MAX_ARRAY_LENGTH) {
            throw new IOException("NBT array length out of bounds: " + len);
        }
    }

    private static void checkListLength(int len) throws IOException {
        if (len < 0 || len > MAX_LIST_LENGTH) {
            throw new IOException("NBT list length out of bounds: " + len);
        }
    }
}
