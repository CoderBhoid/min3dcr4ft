package dev.mine3d.spatial;

import java.util.Objects;

public sealed interface SalienceAlert permits
    SalienceAlert.CellFirstObserved,
    SalienceAlert.HazardAppeared,
    SalienceAlert.InteractableChanged,
    SalienceAlert.BlueprintBlockModified,
    SalienceAlert.PlannedSiteCleared {

    CellKey key();

    long tick();

    enum ChangeKind {
        ADDED,
        REMOVED,
        MOVED,
        CONTENTS_CHANGED
    }

    record CellFirstObserved(CellKey key, long tick) implements SalienceAlert {
        public CellFirstObserved {
            Objects.requireNonNull(key, "key");
        }
    }

    record HazardAppeared(CellKey key, HazardMarker hazard, long tick) implements SalienceAlert {
        public HazardAppeared {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(hazard, "hazard");
        }
    }

    record InteractableChanged(
        CellKey key,
        BlockPos3i pos,
        InteractableKind kind,
        ChangeKind change,
        long tick
    ) implements SalienceAlert {
        public InteractableChanged {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(pos, "pos");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(change, "change");
        }
    }

    record BlueprintBlockModified(
        CellKey key,
        BlockPos3i pos,
        String expectedBlockId,
        String actualBlockId,
        long tick
    ) implements SalienceAlert {
        public BlueprintBlockModified {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(pos, "pos");
            Objects.requireNonNull(expectedBlockId, "expectedBlockId");
            Objects.requireNonNull(actualBlockId, "actualBlockId");
        }
    }

    record PlannedSiteCleared(
        CellKey key,
        String siteId,
        int removedBlocks,
        long tick
    ) implements SalienceAlert {
        public PlannedSiteCleared {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(siteId, "siteId");
            if (siteId.isBlank()) {
                throw new IllegalArgumentException("siteId must not be blank");
            }
            if (removedBlocks < 0) {
                throw new IllegalArgumentException("removedBlocks must be >= 0");
            }
        }
    }
}
