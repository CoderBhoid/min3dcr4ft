package dev.mine3d.spatial;

import java.util.List;

public record SurfaceColumn(int localX, int localZ, List<ExposedVoxel> voxels) {
    public SurfaceColumn {
        if (localX < 0 || localX >= SpatialCell.SECTION_SIZE
            || localZ < 0 || localZ >= SpatialCell.SECTION_SIZE) {
            throw new IllegalArgumentException(
                "local coordinates out of [0, 15]: " + localX + ", " + localZ
            );
        }
        voxels = List.copyOf(voxels);
    }
}
