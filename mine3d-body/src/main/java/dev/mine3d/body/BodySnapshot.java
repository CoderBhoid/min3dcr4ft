package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;

import java.util.List;
import java.util.Objects;

public record BodySnapshot(
    BlockPos3i position,
    Facing facing,
    double health,
    double maxHealth,
    int foodLevel,
    int airTicks,
    int maxAirTicks,
    boolean underwater,
    boolean hasWaterBucket,
    boolean hasFeatherFalling,
    boolean hasFoodItem,
    boolean hasShield,
    double recentDamageTaken,
    BlockPos3i proposedNextStep,
    int proposedDropDepth,
    List<HazardProbe> localHazards,
    long tick
) {
    public BodySnapshot {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(localHazards, "localHazards");
        localHazards = List.copyOf(localHazards);
    }
}
