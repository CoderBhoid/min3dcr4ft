package dev.mine3d.spatial;

import java.util.Objects;
import java.util.Set;

public record PlannedSiteMask(String siteId, Set<BlockPos3i> positions, int minRemovedBlocks) {
    public static final int DEFAULT_MIN_REMOVED_BLOCKS = 3;

    public PlannedSiteMask {
        Objects.requireNonNull(siteId, "siteId");
        if (siteId.isBlank()) {
            throw new IllegalArgumentException("siteId must not be blank");
        }
        positions = Set.copyOf(positions);
        if (minRemovedBlocks < 1) {
            throw new IllegalArgumentException("minRemovedBlocks must be >= 1");
        }
    }

    public PlannedSiteMask(String siteId, Set<BlockPos3i> positions) {
        this(siteId, positions, DEFAULT_MIN_REMOVED_BLOCKS);
    }

    public boolean isEmpty() {
        return positions.isEmpty();
    }
}
