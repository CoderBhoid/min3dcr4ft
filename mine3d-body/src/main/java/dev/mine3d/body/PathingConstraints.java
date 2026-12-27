package dev.mine3d.body;

import java.util.Objects;

public record PathingConstraints(
    int maxSafeDrop,
    int maxNodesExpanded,
    boolean allowWater,
    boolean avoidHazards,
    boolean parkourEnabled,
    boolean bridgingEnabled,
    int foodLevel,
    int expendableBlockCount,
    int bridgeReserve,
    BridgeMode preferredBridgeMode
) {
    public PathingConstraints {
        if (maxSafeDrop < 0) {
            throw new IllegalArgumentException("maxSafeDrop must be >= 0");
        }
        if (maxNodesExpanded < 1) {
            throw new IllegalArgumentException("maxNodesExpanded must be >= 1");
        }
        if (foodLevel < 0) {
            throw new IllegalArgumentException("foodLevel must be >= 0");
        }
        if (expendableBlockCount < 0) {
            throw new IllegalArgumentException("expendableBlockCount must be >= 0");
        }
        if (bridgeReserve < 0) {
            throw new IllegalArgumentException("bridgeReserve must be >= 0");
        }
        Objects.requireNonNull(preferredBridgeMode, "preferredBridgeMode");
        if (preferredBridgeMode == BridgeMode.NONE) {
            preferredBridgeMode = BridgeMode.NINJA;
        }
    }

    public PathingConstraints(
        int maxSafeDrop,
        int maxNodesExpanded,
        boolean allowWater,
        boolean avoidHazards
    ) {
        this(maxSafeDrop, maxNodesExpanded, allowWater, avoidHazards, false, false, 20, 0, 2, BridgeMode.NINJA);
    }

    public static PathingConstraints defaults() {
        return new PathingConstraints(3, 4096, false, true);
    }
}
