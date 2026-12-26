package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Collection;
import java.util.Objects;

public record BoundingBox3i(BlockPos3i min, BlockPos3i max) {
    public BoundingBox3i {
        Objects.requireNonNull(min, "min");
        Objects.requireNonNull(max, "max");
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            throw new IllegalArgumentException("Invalid bounds: min=" + min + ", max=" + max);
        }
    }

    public int sizeX() {
        return max.x() - min.x() + 1;
    }

    public int sizeY() {
        return max.y() - min.y() + 1;
    }

    public int sizeZ() {
        return max.z() - min.z() + 1;
    }

    public long volume() {
        return (long) sizeX() * sizeY() * sizeZ();
    }

    public boolean contains(BlockPos3i pos) {
        Objects.requireNonNull(pos, "pos");
        return pos.x() >= min.x() && pos.x() <= max.x()
            && pos.y() >= min.y() && pos.y() <= max.y()
            && pos.z() >= min.z() && pos.z() <= max.z();
    }

    public static BoundingBox3i fromPositions(Collection<BlockPos3i> positions) {
        Objects.requireNonNull(positions, "positions");
        if (positions.isEmpty()) {
            throw new IllegalArgumentException("positions must not be empty");
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockPos3i pos : positions) {
            Objects.requireNonNull(pos, "position");
            minX = Math.min(minX, pos.x());
            minY = Math.min(minY, pos.y());
            minZ = Math.min(minZ, pos.z());
            maxX = Math.max(maxX, pos.x());
            maxY = Math.max(maxY, pos.y());
            maxZ = Math.max(maxZ, pos.z());
        }
        return new BoundingBox3i(new BlockPos3i(minX, minY, minZ), new BlockPos3i(maxX, maxY, maxZ));
    }
}
