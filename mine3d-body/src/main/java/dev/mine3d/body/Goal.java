package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;

import java.util.Map;
import java.util.Objects;

public sealed interface Goal permits
    Goal.TravelTo,
    Goal.GatherMaterials,
    Goal.BuildBlueprint,
    Goal.FollowEntity,
    Goal.ExploreRadius,
    Goal.IdleGuard {

    record TravelTo(DimensionId dimension, BlockPos3i target, double arrivalRadius) implements Goal {
        public TravelTo {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(target, "target");
            if (!Double.isFinite(arrivalRadius) || arrivalRadius < 0.0) {
                throw new IllegalArgumentException("arrivalRadius must be finite and >= 0");
            }
        }
    }

    record GatherMaterials(Map<String, Integer> itemCounts) implements Goal {
        public GatherMaterials {
            Objects.requireNonNull(itemCounts, "itemCounts");
            itemCounts = Map.copyOf(itemCounts);
            for (Map.Entry<String, Integer> entry : itemCounts.entrySet()) {
                if (entry.getKey().isBlank()) {
                    throw new IllegalArgumentException("item id must not be blank");
                }
                if (entry.getValue() <= 0) {
                    throw new IllegalArgumentException("item count must be > 0 for " + entry.getKey());
                }
            }
        }
    }

    record BuildBlueprint(String blueprintId, BlockPos3i anchor, String mode) implements Goal {
        public BuildBlueprint {
            Objects.requireNonNull(blueprintId, "blueprintId");
            Objects.requireNonNull(anchor, "anchor");
            Objects.requireNonNull(mode, "mode");
            if (blueprintId.isBlank()) {
                throw new IllegalArgumentException("blueprintId must not be blank");
            }
            if (!"creative".equals(mode) && !"survival".equals(mode)) {
                throw new IllegalArgumentException("mode must be 'creative' or 'survival', got: " + mode);
            }
        }
    }

    record FollowEntity(String entityId, double targetDistance) implements Goal {
        public FollowEntity {
            Objects.requireNonNull(entityId, "entityId");
            if (entityId.isBlank()) {
                throw new IllegalArgumentException("entityId must not be blank");
            }
            if (!Double.isFinite(targetDistance) || targetDistance < 0.0) {
                throw new IllegalArgumentException("targetDistance must be finite and >= 0");
            }
        }
    }

    record ExploreRadius(BlockPos3i center, int radiusBlocks) implements Goal {
        public ExploreRadius {
            Objects.requireNonNull(center, "center");
            if (radiusBlocks < 0) {
                throw new IllegalArgumentException("radiusBlocks must be >= 0");
            }
        }
    }

    record IdleGuard() implements Goal {
    }
}
