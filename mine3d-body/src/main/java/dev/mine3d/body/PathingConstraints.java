package dev.mine3d.body;

public record PathingConstraints(
    int maxSafeDrop,
    int maxNodesExpanded,
    boolean allowWater,
    boolean avoidHazards
) {
    public PathingConstraints {
        if (maxSafeDrop < 0) {
            throw new IllegalArgumentException("maxSafeDrop must be >= 0");
        }
        if (maxNodesExpanded < 1) {
            throw new IllegalArgumentException("maxNodesExpanded must be >= 1");
        }
    }

    public static PathingConstraints defaults() {
        return new PathingConstraints(3, 4096, false, true);
    }
}
