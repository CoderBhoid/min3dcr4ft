package dev.mine3d.bridge.spi;

import dev.mine3d.spatial.SpatialCell;

public interface Mine3DMemoryListener {
    String id();

    void onCellUpdated(SpatialCell cell);
}
