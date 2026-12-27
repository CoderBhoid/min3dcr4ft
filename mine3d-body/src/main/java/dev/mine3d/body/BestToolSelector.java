package dev.mine3d.body;

import java.util.List;
import java.util.Objects;

public final class BestToolSelector {
    private BestToolSelector() {
    }

    public static int selectBestSlot(List<ToolCandidate> candidates, float targetHardness, int hotbarSize) {
        return selectBestSlot(candidates, targetHardness, hotbarSize, false);
    }

    public static int selectBestSlot(
        List<ToolCandidate> candidates,
        float targetHardness,
        int hotbarSize,
        boolean requiresCorrectTool
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return -1;
        }
        if (hotbarSize < 0) {
            throw new IllegalArgumentException("hotbarSize must be >= 0");
        }

        if (!Float.isFinite(targetHardness) || targetHardness <= 0.0f) {
            ToolCandidate best = null;
            for (ToolCandidate candidate : candidates) {
                Objects.requireNonNull(candidate, "candidate");
                if (best == null || compareNonEffective(candidate, best, hotbarSize) < 0) {
                    best = candidate;
                }
            }
            return best.slot();
        }

        ToolCandidate bestEffective = null;
        ToolCandidate bestFallback = null;
        for (ToolCandidate candidate : candidates) {
            Objects.requireNonNull(candidate, "candidate");
            boolean effective = isEffective(candidate, requiresCorrectTool);
            if (effective) {
                if (bestEffective == null || compareEffective(candidate, bestEffective, hotbarSize) < 0) {
                    bestEffective = candidate;
                }
            } else if (bestEffective == null) {
                if (bestFallback == null || compareNonEffective(candidate, bestFallback, hotbarSize) < 0) {
                    bestFallback = candidate;
                }
            }
        }
        return bestEffective != null ? bestEffective.slot() : bestFallback.slot();
    }

    private static boolean isEffective(ToolCandidate candidate, boolean requiresCorrectTool) {
        if (requiresCorrectTool) {
            return candidate.correctForDrops();
        }
        return candidate.correctForDrops() || candidate.destroySpeed() > 1.0f;
    }

    private static int compareEffective(ToolCandidate a, ToolCandidate b, int hotbarSize) {
        int cmp = Boolean.compare(b.correctForDrops(), a.correctForDrops());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Float.compare(b.destroySpeed(), a.destroySpeed());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Boolean.compare(isHealthy(b), isHealthy(a));
        if (cmp != 0) {
            return cmp;
        }
        cmp = Boolean.compare(inHotbar(b, hotbarSize), inHotbar(a, hotbarSize));
        if (cmp != 0) {
            return cmp;
        }
        cmp = Integer.compare(durabilityRank(b), durabilityRank(a));
        if (cmp != 0) {
            return cmp;
        }
        return Integer.compare(a.slot(), b.slot());
    }

    private static int compareNonEffective(ToolCandidate a, ToolCandidate b, int hotbarSize) {
        int cmp = Boolean.compare(a.damageable(), b.damageable());
        if (cmp != 0) {
            return cmp;
        }
        if (!a.damageable()) {
            cmp = Boolean.compare(b.itemId().isEmpty(), a.itemId().isEmpty());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Boolean.compare(inHotbar(b, hotbarSize), inHotbar(a, hotbarSize));
            if (cmp != 0) {
                return cmp;
            }
            return Integer.compare(a.slot(), b.slot());
        }
        cmp = Integer.compare(b.remainingDurability(), a.remainingDurability());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Boolean.compare(inHotbar(b, hotbarSize), inHotbar(a, hotbarSize));
        if (cmp != 0) {
            return cmp;
        }
        return Integer.compare(a.slot(), b.slot());
    }

    private static boolean isHealthy(ToolCandidate candidate) {
        return !candidate.damageable() || candidate.remainingDurability() > 1;
    }

    private static boolean inHotbar(ToolCandidate candidate, int hotbarSize) {
        return candidate.slot() < hotbarSize;
    }

    private static int durabilityRank(ToolCandidate candidate) {
        return candidate.damageable() ? candidate.remainingDurability() : Integer.MAX_VALUE;
    }
}
