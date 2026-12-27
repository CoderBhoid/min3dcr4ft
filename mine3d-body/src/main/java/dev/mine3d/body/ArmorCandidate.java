package dev.mine3d.body;

import java.util.Objects;

public record ArmorCandidate(
    int slot,
    String armorSlot,
    String itemId,
    double armor,
    double toughness,
    double knockbackResistance,
    int remainingDurability,
    boolean damageable,
    boolean currentlyEquipped
) {
    public ArmorCandidate {
        if (slot < 0) {
            throw new IllegalArgumentException("slot must be >= 0");
        }
        Objects.requireNonNull(armorSlot, "armorSlot");
        if (armorSlot.isBlank()) {
            throw new IllegalArgumentException("armorSlot must not be blank");
        }
        Objects.requireNonNull(itemId, "itemId");
        if (itemId.isBlank()) {
            throw new IllegalArgumentException("itemId must not be blank");
        }
        if (!Double.isFinite(armor) || armor < 0.0) {
            throw new IllegalArgumentException("armor must be finite and >= 0");
        }
        if (!Double.isFinite(toughness) || toughness < 0.0) {
            throw new IllegalArgumentException("toughness must be finite and >= 0");
        }
        if (!Double.isFinite(knockbackResistance) || knockbackResistance < 0.0) {
            throw new IllegalArgumentException("knockbackResistance must be finite and >= 0");
        }
        if (remainingDurability < 0) {
            throw new IllegalArgumentException("remainingDurability must be >= 0");
        }
    }
}
