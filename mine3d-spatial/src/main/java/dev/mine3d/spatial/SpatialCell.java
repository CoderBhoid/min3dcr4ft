package dev.mine3d.spatial;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record SpatialCell(
    CellKey key,
    int[] sectionTopY,
    List<SurfaceColumn> surfaceColumns,
    Set<FeatureTag> features,
    Map<BlockPos3i, InteractableRecord> interactables,
    Map<BlockPos3i, HazardMarker> hazards,
    Map<String, EntitySighting> entities,
    long lastObservedTick,
    String observedByAgentId
) {
    public static final int SECTION_SIZE = 16;
    public static final int HEIGHTMAP_LENGTH = SECTION_SIZE * SECTION_SIZE;
    public static final int EMPTY_TOP_Y = Integer.MIN_VALUE;

    public SpatialCell {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(sectionTopY, "sectionTopY");
        if (sectionTopY.length != HEIGHTMAP_LENGTH) {
            throw new IllegalArgumentException(
                "sectionTopY must have length " + HEIGHTMAP_LENGTH + ", got " + sectionTopY.length
            );
        }
        sectionTopY = sectionTopY.clone();
        surfaceColumns = List.copyOf(surfaceColumns);
        features = Set.copyOf(features);
        interactables = Map.copyOf(interactables);
        hazards = Map.copyOf(hazards);
        entities = Map.copyOf(entities);
        Objects.requireNonNull(observedByAgentId, "observedByAgentId");
    }

    @Override
    public int[] sectionTopY() {
        return sectionTopY.clone();
    }

    public int[] sectionTopYCopy() {
        return sectionTopY.clone();
    }

    public int topYAt(int localX, int localZ) {
        if (localX < 0 || localX >= SECTION_SIZE || localZ < 0 || localZ >= SECTION_SIZE) {
            throw new IllegalArgumentException(
                "local coordinates out of [0, 15]: " + localX + ", " + localZ
            );
        }
        return sectionTopY[localZ * SECTION_SIZE + localX];
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SpatialCell other)) {
            return false;
        }
        return lastObservedTick == other.lastObservedTick
            && key.equals(other.key)
            && Arrays.equals(sectionTopY, other.sectionTopY)
            && surfaceColumns.equals(other.surfaceColumns)
            && features.equals(other.features)
            && interactables.equals(other.interactables)
            && hazards.equals(other.hazards)
            && entities.equals(other.entities)
            && observedByAgentId.equals(other.observedByAgentId);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(
            key,
            surfaceColumns,
            features,
            interactables,
            hazards,
            entities,
            lastObservedTick,
            observedByAgentId
        );
        return 31 * result + Arrays.hashCode(sectionTopY);
    }

    @Override
    public String toString() {
        return "SpatialCell[key=" + key
            + ", sectionTopY=" + Arrays.toString(sectionTopY)
            + ", surfaceColumns=" + surfaceColumns
            + ", features=" + features
            + ", interactables=" + interactables
            + ", hazards=" + hazards
            + ", entities=" + entities
            + ", lastObservedTick=" + lastObservedTick
            + ", observedByAgentId=" + observedByAgentId
            + "]";
    }
}
