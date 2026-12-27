package dev.mine3d.builder.schem;

import java.io.ByteArrayOutputStream;
import java.util.Objects;

public final class VarIntCodec {
    private VarIntCodec() {
    }

    public static byte[] encode(int[] values) {
        Objects.requireNonNull(values, "values");
        ByteArrayOutputStream out = new ByteArrayOutputStream(values.length);
        for (int value : values) {
            if (value < 0) {
                throw new IllegalArgumentException("VarInt value must be non-negative: " + value);
            }
            int cur = value;
            while ((cur & ~0x7F) != 0) {
                out.write((cur & 0x7F) | 0x80);
                cur >>>= 7;
            }
            out.write(cur);
        }
        return out.toByteArray();
    }

    public static int[] decode(byte[] data, int expectedCount) {
        Objects.requireNonNull(data, "data");
        if (expectedCount < 0) {
            throw new IllegalArgumentException("expectedCount must be >= 0");
        }
        int[] result = new int[expectedCount];
        int idx = 0;
        int count = 0;
        while (idx < data.length) {
            if (count >= expectedCount) {
                throw new IllegalArgumentException("VarInt stream contains more than " + expectedCount + " values");
            }
            int value = 0;
            int shift = 0;
            while (true) {
                if (idx >= data.length) {
                    throw new IllegalArgumentException("Truncated VarInt at byte index " + idx);
                }
                if (shift >= 35) {
                    throw new IllegalArgumentException("VarInt overflow: shift >= 35");
                }
                int b = data[idx++] & 0xFF;
                if (shift == 28 && (b & 0xF8) != 0) {
                    throw new IllegalArgumentException("VarInt overflow: exceeds 31-bit non-negative int");
                }
                value |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    break;
                }
                shift += 7;
            }
            result[count++] = value;
        }
        if (count != expectedCount) {
            throw new IllegalArgumentException("Expected " + expectedCount + " VarInt values, decoded " + count);
        }
        return result;
    }
}
