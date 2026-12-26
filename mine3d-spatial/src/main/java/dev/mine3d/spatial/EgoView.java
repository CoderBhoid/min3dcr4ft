package dev.mine3d.spatial;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record EgoView(
    BlockPos3i agentPos,
    Facing facing,
    DimensionId dimension,
    long currentTick,
    List<EgoInnerEntry> inner,
    List<EgoMidVoxel> midVoxels,
    List<EgoInteractable> midInteractables,
    List<EgoHazard> midHazards,
    List<EgoLandmark> landmarks,
    List<EgoEntity> entities
) {
    public EgoView {
        Objects.requireNonNull(agentPos, "agentPos");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(dimension, "dimension");
        inner = List.copyOf(inner);
        midVoxels = List.copyOf(midVoxels);
        midInteractables = List.copyOf(midInteractables);
        midHazards = List.copyOf(midHazards);
        landmarks = List.copyOf(landmarks);
        entities = List.copyOf(entities);
    }

    public record EgoInnerEntry(
        RelativeVec3 rel,
        BlockPos3i pos,
        String blockId,
        boolean walkable,
        boolean solidFooting,
        int dropDepth,
        int headroom,
        boolean fluid,
        HazardKind hazard,
        InteractableKind interactable
    ) {
    }

    public record EgoMidVoxel(
        RelativeVec3 rel,
        BlockPos3i pos,
        String blockId,
        boolean walkable,
        boolean fluid,
        boolean hazardous
    ) {
    }

    public record EgoInteractable(
        RelativeVec3 rel,
        BlockPos3i pos,
        InteractableKind kind,
        String blockId,
        Map<String, Integer> containerSummary,
        long observedTick
    ) {
        public EgoInteractable {
            containerSummary = Map.copyOf(containerSummary);
        }
    }

    public record EgoHazard(
        RelativeVec3 rel,
        BlockPos3i pos,
        HazardKind kind,
        int severity,
        long observedTick
    ) {
    }

    public record EgoLandmark(
        String name,
        RelativeVec3 rel,
        BlockPos3i pos,
        String notes
    ) {
    }

    public record EgoEntity(
        String entityId,
        String type,
        RelativeVec3 rel,
        BlockPos3i pos,
        long lastSeenTick,
        long ttlTicks
    ) {
    }
}
