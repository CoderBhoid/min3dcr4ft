package dev.mine3d.builder.craft;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public record CraftPlan(
    CraftRecipe recipe,
    int craftsNeeded,
    int totalOutput,
    boolean requiresTable,
    List<SlotAssignment> assignments,
    Map<String, Integer> consumedItems
) {
    public CraftPlan {
        Objects.requireNonNull(recipe, "recipe");
        if (craftsNeeded < 1) {
            throw new IllegalArgumentException("craftsNeeded must be >= 1: " + craftsNeeded);
        }
        int expectedOutput = Math.multiplyExact(craftsNeeded, recipe.outputCount());
        if (totalOutput != expectedOutput) {
            throw new IllegalArgumentException(
                "totalOutput " + totalOutput + " does not match expected " + expectedOutput
            );
        }
        Objects.requireNonNull(assignments, "assignments");
        assignments = List.copyOf(assignments);
        Objects.requireNonNull(consumedItems, "consumedItems");
        TreeMap<String, Integer> sorted = new TreeMap<>();
        for (Map.Entry<String, Integer> entry : consumedItems.entrySet()) {
            String key = CraftIngredient.normalizeItemId(entry.getKey());
            int qty = Objects.requireNonNull(entry.getValue(), "consumed quantity");
            if (qty < 0) {
                throw new IllegalArgumentException("Negative consumed quantity for " + key + ": " + qty);
            }
            if (qty > 0) {
                sorted.merge(key, qty, Integer::sum);
            }
        }
        consumedItems = Collections.unmodifiableMap(sorted);
    }
}
