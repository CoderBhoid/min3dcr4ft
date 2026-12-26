package dev.mine3d.spatial;

import java.util.Objects;

public record BlockPos3i(int x, int y, int z) {
    public BlockPos3i add(int dx, int dy, int dz) {
        return new BlockPos3i(x + dx, y + dy, z + dz);
    }

    public int chunkX() {
        return Math.floorDiv(x, 16);
    }

    public int chunkY() {
        return Math.floorDiv(y, 16);
    }

    public int chunkZ() {
        return Math.floorDiv(z, 16);
    }

    public int localX() {
        return Math.floorMod(x, 16);
    }

    public int localY() {
        return Math.floorMod(y, 16);
    }

    public int localZ() {
        return Math.floorMod(z, 16);
    }

    public String toKeyString() {
        return x + "," + y + "," + z;
    }

    public static BlockPos3i fromKeyString(String key) {
        Objects.requireNonNull(key, "key");
        String[] parts = key.split(",", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("Invalid BlockPos3i key: " + key);
        }
        return new BlockPos3i(
            Integer.parseInt(parts[0]),
            Integer.parseInt(parts[1]),
            Integer.parseInt(parts[2])
        );
    }

    public long distanceSquared(BlockPos3i other) {
        Objects.requireNonNull(other, "other");
        long dx = (long) x - other.x;
        long dy = (long) y - other.y;
        long dz = (long) z - other.z;
        return dx * dx + dy * dy + dz * dz;
    }

    public double distanceTo(BlockPos3i other) {
        return Math.sqrt((double) distanceSquared(other));
    }
}
