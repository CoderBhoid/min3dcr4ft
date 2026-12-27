package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Objects;

public record PathStep(
    BlockPos3i pos,
    MoveType moveType,
    boolean sprint,
    BridgeMode bridgeMode,
    BlockPos3i supportPos
) {
    public PathStep {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(moveType, "moveType");
        Objects.requireNonNull(bridgeMode, "bridgeMode");
        if (moveType == MoveType.BRIDGE_STEP) {
            Objects.requireNonNull(supportPos, "supportPos");
            if (bridgeMode == BridgeMode.NONE) {
                throw new IllegalArgumentException("BRIDGE_STEP requires a concrete BridgeMode");
            }
        }
    }
}
