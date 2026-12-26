package dev.mine3d.spatial;

import java.util.Objects;

public enum Facing {
    NORTH(0, -1),
    SOUTH(0, 1),
    EAST(1, 0),
    WEST(-1, 0);

    private final int dx;
    private final int dz;

    Facing(int dx, int dz) {
        this.dx = dx;
        this.dz = dz;
    }

    public int dx() {
        return dx;
    }

    public int dz() {
        return dz;
    }

    public Facing opposite() {
        return switch (this) {
            case NORTH -> SOUTH;
            case SOUTH -> NORTH;
            case EAST -> WEST;
            case WEST -> EAST;
        };
    }

    public Facing rotateLeft() {
        return switch (this) {
            case NORTH -> WEST;
            case WEST -> SOUTH;
            case SOUTH -> EAST;
            case EAST -> NORTH;
        };
    }

    public Facing rotateRight() {
        return switch (this) {
            case NORTH -> EAST;
            case EAST -> SOUTH;
            case SOUTH -> WEST;
            case WEST -> NORTH;
        };
    }

    public RelativeVec3 toRelative(BlockPos3i origin, BlockPos3i target) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(target, "target");
        int vx = target.x() - origin.x();
        int vy = target.y() - origin.y();
        int vz = target.z() - origin.z();
        Facing rightDir = rotateRight();
        int forward = vx * dx + vz * dz;
        int right = vx * rightDir.dx + vz * rightDir.dz;
        return new RelativeVec3(forward, right, vy);
    }

    public BlockPos3i toAbsolute(BlockPos3i origin, RelativeVec3 rel) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(rel, "rel");
        Facing rightDir = rotateRight();
        return new BlockPos3i(
            origin.x() + rel.forward() * dx + rel.right() * rightDir.dx,
            origin.y() + rel.up(),
            origin.z() + rel.forward() * dz + rel.right() * rightDir.dz
        );
    }
}
