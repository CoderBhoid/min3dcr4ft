package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Objects;

public final class StuckWatchdog {
    public enum Action {
        NONE,
        NUDGE,
        REPLAN,
        EXHAUSTED
    }

    private final int nudgeTicks;
    private final int replanTicks;
    private final int maxReplans;
    private final double minProgressBlocks;

    private BlockPos3i trackedWaypoint;
    private double bestDistance = Double.POSITIVE_INFINITY;
    private int stalledTicks;
    private int replanCount;

    public StuckWatchdog(int nudgeTicks, int replanTicks, int maxReplans, double minProgressBlocks) {
        if (nudgeTicks < 1) {
            throw new IllegalArgumentException("nudgeTicks must be >= 1");
        }
        if (replanTicks < nudgeTicks) {
            throw new IllegalArgumentException("replanTicks must be >= nudgeTicks");
        }
        if (maxReplans < 0) {
            throw new IllegalArgumentException("maxReplans must be >= 0");
        }
        if (!Double.isFinite(minProgressBlocks) || minProgressBlocks < 0.0) {
            throw new IllegalArgumentException("minProgressBlocks must be finite and >= 0");
        }
        this.nudgeTicks = nudgeTicks;
        this.replanTicks = replanTicks;
        this.maxReplans = maxReplans;
        this.minProgressBlocks = minProgressBlocks;
    }

    public static StuckWatchdog defaults() {
        return new StuckWatchdog(20, 40, 3, 0.35);
    }

    public Action update(BlockPos3i currentPos, BlockPos3i targetWaypoint) {
        Objects.requireNonNull(currentPos, "currentPos");
        if (targetWaypoint == null) {
            return Action.NONE;
        }
        if (!Objects.equals(trackedWaypoint, targetWaypoint)) {
            resetForNewWaypoint(targetWaypoint);
        }
        double distance = currentPos.distanceTo(targetWaypoint);
        if (Double.isInfinite(bestDistance)) {
            bestDistance = distance;
            stalledTicks = 0;
            return Action.NONE;
        }
        if (bestDistance - distance >= minProgressBlocks) {
            bestDistance = distance;
            stalledTicks = 0;
            return Action.NONE;
        }
        stalledTicks++;
        if (stalledTicks >= replanTicks) {
            if (replanCount < maxReplans) {
                replanCount++;
                stalledTicks = 0;
                return Action.REPLAN;
            }
            return Action.EXHAUSTED;
        }
        if (stalledTicks >= nudgeTicks) {
            return Action.NUDGE;
        }
        return Action.NONE;
    }

    public int replanCount() {
        return replanCount;
    }

    public void reset() {
        trackedWaypoint = null;
        bestDistance = Double.POSITIVE_INFINITY;
        stalledTicks = 0;
        replanCount = 0;
    }

    public void resetForNewWaypoint(BlockPos3i waypoint) {
        trackedWaypoint = waypoint;
        bestDistance = Double.POSITIVE_INFINITY;
        stalledTicks = 0;
    }
}
