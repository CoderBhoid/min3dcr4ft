package dev.mine3d.body;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class BestArmorSelector {
    private BestArmorSelector() {
    }

    public static Optional<ArmorCandidate> selectBest(List<ArmorCandidate> candidates, String armorSlot) {
        if (candidates == null || candidates.isEmpty() || armorSlot == null || armorSlot.isBlank()) {
            return Optional.empty();
        }

        ArmorCandidate best = null;
        for (ArmorCandidate candidate : candidates) {
            Objects.requireNonNull(candidate, "candidate");
            if (!candidate.armorSlot().equalsIgnoreCase(armorSlot)) {
                continue;
            }
            if (best == null || compareArmor(candidate, best) < 0) {
                best = candidate;
            }
        }
        return Optional.ofNullable(best);
    }

    private static int compareArmor(ArmorCandidate a, ArmorCandidate b) {
        int cmp = Double.compare(b.armor(), a.armor());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Double.compare(b.toughness(), a.toughness());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Double.compare(b.knockbackResistance(), a.knockbackResistance());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Boolean.compare(isHealthy(b), isHealthy(a));
        if (cmp != 0) {
            return cmp;
        }
        cmp = Boolean.compare(b.currentlyEquipped(), a.currentlyEquipped());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Integer.compare(durabilityRank(b), durabilityRank(a));
        if (cmp != 0) {
            return cmp;
        }
        return Integer.compare(a.slot(), b.slot());
    }

    private static boolean isHealthy(ArmorCandidate candidate) {
        return !candidate.damageable() || candidate.remainingDurability() > 1;
    }

    private static int durabilityRank(ArmorCandidate candidate) {
        return candidate.damageable() ? candidate.remainingDurability() : Integer.MAX_VALUE;
    }
}
