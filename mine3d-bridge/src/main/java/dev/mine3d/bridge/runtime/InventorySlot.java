package dev.mine3d.bridge.runtime;

import java.util.Objects;

public record InventorySlot(int slot, String itemId, int count) {
    public InventorySlot {
        if (slot < 0) {
            throw new IllegalArgumentException("slot must be >= 0");
        }
        Objects.requireNonNull(itemId, "itemId");
        if (itemId.isBlank()) {
            throw new IllegalArgumentException("itemId must not be blank");
        }
        if (count < 0) {
            throw new IllegalArgumentException("count must be >= 0");
        }
    }
}
