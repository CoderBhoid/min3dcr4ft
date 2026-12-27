package dev.mine3d.builder.craft;

public record SlotAssignment(int row, int col, String itemId, int countPerSlot) {
    public SlotAssignment {
        if (row < 0 || row > 2) {
            throw new IllegalArgumentException("row must be in 0..2: " + row);
        }
        if (col < 0 || col > 2) {
            throw new IllegalArgumentException("col must be in 0..2: " + col);
        }
        itemId = CraftIngredient.normalizeItemId(itemId);
        if (countPerSlot < 1) {
            throw new IllegalArgumentException("countPerSlot must be >= 1: " + countPerSlot);
        }
    }
}
