package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

public final class StandTileSelector {
    public static final float DEFAULT_FACING_YAW_TOLERANCE = 30.0f;
    public static final int DEFAULT_MAX_PROBES = 32;
    public static final double STANDING_EYE_HEIGHT = 1.62;

    private static final Comparator<BlockPos3i> POS_ORDER =
        Comparator.comparingInt(BlockPos3i::y)
            .thenComparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::z);

    private StandTileSelector() {
    }

    public static BlockPos3i select(
        WalkabilityGrid grid,
        BlockPos3i playerPos,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach,
        Float preferredYaw,
        double aimX,
        double aimY,
        double aimZ,
        Predicate<BlockPos3i> hasLineOfSight,
        Predicate<BlockPos3i> isReachable
    ) {
        return select(
            grid,
            playerPos,
            target,
            avoidStandingIn,
            maxReach,
            preferredYaw,
            aimX,
            aimY,
            aimZ,
            hasLineOfSight,
            isReachable,
            DEFAULT_FACING_YAW_TOLERANCE,
            DEFAULT_MAX_PROBES
        );
    }

    public static BlockPos3i select(
        WalkabilityGrid grid,
        BlockPos3i playerPos,
        BlockPos3i target,
        Set<BlockPos3i> avoidStandingIn,
        double maxReach,
        Float preferredYaw,
        double aimX,
        double aimY,
        double aimZ,
        Predicate<BlockPos3i> hasLineOfSight,
        Predicate<BlockPos3i> isReachable,
        float facingYawTolerance,
        int maxProbes
    ) {
        Objects.requireNonNull(grid, "grid");
        Objects.requireNonNull(playerPos, "playerPos");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(avoidStandingIn, "avoidStandingIn");
        Objects.requireNonNull(hasLineOfSight, "hasLineOfSight");
        Objects.requireNonNull(isReachable, "isReachable");
        if (!Double.isFinite(maxReach) || maxReach <= 0.0) {
            throw new IllegalArgumentException("maxReach must be finite and > 0");
        }
        if (!Float.isFinite(facingYawTolerance) || facingYawTolerance <= 0.0f) {
            throw new IllegalArgumentException("facingYawTolerance must be finite and > 0");
        }
        if (maxProbes < 1) {
            throw new IllegalArgumentException("maxProbes must be >= 1");
        }

        List<BlockPos3i> candidates = new ArrayList<>();
        double maxReachSq = maxReach * maxReach;
        for (int dy = -4; dy <= 2; dy++) {
            int y = target.y() + dy;
            for (int dx = -3; dx <= 3; dx++) {
                int x = target.x() + dx;
                for (int dz = -3; dz <= 3; dz++) {
                    int z = target.z() + dz;
                    BlockPos3i stand = new BlockPos3i(x, y, z);
                    BlockPos3i head = stand.add(0, 1, 0);
                    if (avoidStandingIn.contains(stand) || avoidStandingIn.contains(head)) {
                        continue;
                    }
                    double ex = (x + 0.5) - (target.x() + 0.5);
                    double ey = (y + STANDING_EYE_HEIGHT) - (target.y() + 0.5);
                    double ez = (z + 0.5) - (target.z() + 0.5);
                    if (ex * ex + ey * ey + ez * ez > maxReachSq) {
                        continue;
                    }
                    BlockPos3i ground = stand.add(0, -1, 0);
                    if (!grid.isStandable(ground) || grid.isHazard(ground)) {
                        continue;
                    }
                    if (!grid.isPassable(stand) || grid.isHazard(stand)) {
                        continue;
                    }
                    if (!grid.isPassable(head) || grid.isHazard(head)) {
                        continue;
                    }
                    candidates.add(stand);
                }
            }
        }

        if (preferredYaw != null) {
            candidates.sort(Comparator
                .comparingInt((BlockPos3i c) -> yawDiffDegrees(yawToward(c, aimX, aimZ), preferredYaw) <= facingYawTolerance ? 0 : 1)
                .thenComparingInt((BlockPos3i c) -> (int) (yawDiffDegrees(yawToward(c, aimX, aimZ), preferredYaw) / 15.0f))
                .thenComparingInt((BlockPos3i c) -> Math.abs(c.y() - playerPos.y()) <= 1 ? 0 : 1)
                .thenComparingLong(playerPos::distanceSquared)
                .thenComparing(POS_ORDER));
        } else {
            candidates.sort(Comparator
                .comparingInt((BlockPos3i c) -> Math.abs(c.y() - playerPos.y()) <= 1 ? 0 : 1)
                .thenComparingLong(playerPos::distanceSquared)
                .thenComparing(POS_ORDER));
        }

        int probes = 0;
        for (BlockPos3i candidate : candidates) {
            if (!hasLineOfSight.test(candidate)) {
                continue;
            }
            if (candidate.equals(playerPos)) {
                return candidate;
            }
            if (probes >= maxProbes) {
                break;
            }
            probes++;
            if (isReachable.test(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static float yawToward(BlockPos3i tile, double aimX, double aimZ) {
        return SmoothLookController.yawToward(aimX - (tile.x() + 0.5), aimZ - (tile.z() + 0.5));
    }

    private static float yawDiffDegrees(float a, float b) {
        return Math.abs(SmoothLookController.wrapDegrees(a - b));
    }
}
