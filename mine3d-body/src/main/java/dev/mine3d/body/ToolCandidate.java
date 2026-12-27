package dev.mine3d.body;

import java.util.Objects;

public record ToolCandidate(
    int slot,
    String itemId,
    float destroySpeed,
    boolean correctForDrops,
    boolean damageable,
    int remainingDurability
) {
    public ToolCandidate {
        if (slot < 0) {
            throw new IllegalArgumentException("slot must be >= 0");
        }
        Objects.requireNonNull(itemId, "itemId");
        if (!Float.isFinite(destroySpeed) || destroySpeed < 0.0f) {
            throw new IllegalArgumentException("destroySpeed must be finite and >= 0");
        }
        if (remainingDurability < 0) {
            throw new IllegalArgumentException("remainingDurability must be >= 0");
        }
    }
}
