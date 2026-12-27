package dev.mine3d.builder.litematic;

import java.util.Objects;

public final class BitPackedLongArray {
    private BitPackedLongArray() {
    }

    public static int bitsPerEntry(int paletteSize) {
        return Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, paletteSize) - 1));
    }

    public static long[] pack(int[] values, int bitsPerEntry) {
        Objects.requireNonNull(values, "values");
        validateBitsPerEntry(bitsPerEntry);
        long totalLongs = ((long) values.length * bitsPerEntry + 63L) / 64L;
        if (totalLongs > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Packed array exceeds max array size: " + totalLongs);
        }
        long mask = (1L << bitsPerEntry) - 1L;
        long[] out = new long[(int) totalLongs];
        for (int i = 0; i < values.length; i++) {
            int value = values[i];
            if (value < 0 || value > mask) {
                throw new IllegalArgumentException(
                    "Value " + value + " out of range for " + bitsPerEntry + " bits [0.." + mask + "]"
                );
            }
            long bitOffset = (long) i * bitsPerEntry;
            int longIdx = (int) (bitOffset >>> 6);
            int bitInLong = (int) (bitOffset & 63L);
            long masked = value & mask;
            out[longIdx] |= masked << bitInLong;
            if (bitInLong + bitsPerEntry > 64) {
                out[longIdx + 1] |= masked >>> (64 - bitInLong);
            }
        }
        return out;
    }

    public static int[] unpack(long[] data, int count, int bitsPerEntry) {
        Objects.requireNonNull(data, "data");
        if (count < 0) {
            throw new IllegalArgumentException("count must be >= 0: " + count);
        }
        validateBitsPerEntry(bitsPerEntry);
        long requiredLongs = ((long) count * bitsPerEntry + 63L) / 64L;
        if (data.length < requiredLongs) {
            throw new IllegalArgumentException(
                "Packed long array too short: need " + requiredLongs + " longs for " + count + " entries at " + bitsPerEntry + " bits, got " + data.length
            );
        }
        long mask = (1L << bitsPerEntry) - 1L;
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            long bitOffset = (long) i * bitsPerEntry;
            int longIdx = (int) (bitOffset >>> 6);
            int bitInLong = (int) (bitOffset & 63L);
            long raw = data[longIdx] >>> bitInLong;
            if (bitInLong + bitsPerEntry > 64) {
                raw |= data[longIdx + 1] << (64 - bitInLong);
            }
            out[i] = (int) (raw & mask);
        }
        return out;
    }

    private static void validateBitsPerEntry(int bitsPerEntry) {
        if (bitsPerEntry < 2 || bitsPerEntry > 32) {
            throw new IllegalArgumentException("bitsPerEntry must be in [2, 32], got " + bitsPerEntry);
        }
    }
}
