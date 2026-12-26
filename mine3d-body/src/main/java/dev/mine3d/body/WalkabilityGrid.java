package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

@FunctionalInterface
public interface WalkabilityGrid {
    CellCondition cellAt(BlockPos3i pos);

    default boolean isPassable(BlockPos3i pos) {
        return switch (cellAt(pos)) {
            case AIR, WALKABLE, WATER -> true;
            case SOLID, HAZARD_LAVA, HAZARD_FIRE, HAZARD_CACTUS, HAZARD_POWDERED_SNOW -> false;
        };
    }

    default boolean isStandable(BlockPos3i pos) {
        return switch (cellAt(pos)) {
            case SOLID, WALKABLE -> true;
            case AIR, WATER, HAZARD_LAVA, HAZARD_FIRE, HAZARD_CACTUS, HAZARD_POWDERED_SNOW -> false;
        };
    }

    default boolean isHazard(BlockPos3i pos) {
        return switch (cellAt(pos)) {
            case HAZARD_LAVA, HAZARD_FIRE, HAZARD_CACTUS, HAZARD_POWDERED_SNOW -> true;
            case WALKABLE, SOLID, WATER, AIR -> false;
        };
    }
}
