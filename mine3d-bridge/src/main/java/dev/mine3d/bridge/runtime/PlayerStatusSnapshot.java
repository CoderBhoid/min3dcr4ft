package dev.mine3d.bridge.runtime;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.Facing;

import java.util.List;
import java.util.Objects;

public record PlayerStatusSnapshot(
    DimensionId dimension,
    BlockPos3i position,
    float yaw,
    float pitch,
    Facing facing,
    double health,
    double maxHealth,
    int foodLevel,
    float saturation,
    int airTicks,
    int maxAirTicks,
    boolean underwater,
    String gameMode,
    int selectedSlot,
    List<InventorySlot> inventory,
    long tick,
    String worldId
) {
    public PlayerStatusSnapshot {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(gameMode, "gameMode");
        Objects.requireNonNull(inventory, "inventory");
        Objects.requireNonNull(worldId, "worldId");
        inventory = List.copyOf(inventory);
    }
}
