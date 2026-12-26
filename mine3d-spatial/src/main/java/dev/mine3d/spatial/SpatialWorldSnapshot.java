package dev.mine3d.spatial;

import java.util.List;

public record SpatialWorldSnapshot(
    int schemaVersion,
    List<SpatialCell> cells,
    List<Landmark> landmarks
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public SpatialWorldSnapshot {
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be >= 1, got " + schemaVersion);
        }
        cells = List.copyOf(cells);
        landmarks = List.copyOf(landmarks);
    }

    public SpatialWorldSnapshot(List<SpatialCell> cells, List<Landmark> landmarks) {
        this(CURRENT_SCHEMA_VERSION, cells, landmarks);
    }
}
