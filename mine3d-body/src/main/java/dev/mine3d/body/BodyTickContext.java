package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record BodyTickContext(
    double posX,
    double posY,
    double posZ,
    float currentYaw,
    float currentPitch,
    boolean onGround,
    boolean inWater,
    Integer foodHotbarSlot,
    Map<String, BlockPos3i> visibleEntityPositions,
    Map<String, Integer> inventoryCounts,
    List<BlockPos3i> nearbyTargetBlocks,
    double maxLookStepDegrees
) {
    public BodyTickContext {
        Objects.requireNonNull(visibleEntityPositions, "visibleEntityPositions");
        Objects.requireNonNull(inventoryCounts, "inventoryCounts");
        Objects.requireNonNull(nearbyTargetBlocks, "nearbyTargetBlocks");
        if (!Double.isFinite(maxLookStepDegrees) || maxLookStepDegrees < 0.0) {
            throw new IllegalArgumentException("maxLookStepDegrees must be finite and >= 0");
        }
        visibleEntityPositions = Map.copyOf(visibleEntityPositions);
        inventoryCounts = Map.copyOf(inventoryCounts);
        nearbyTargetBlocks = List.copyOf(nearbyTargetBlocks);
    }
}
