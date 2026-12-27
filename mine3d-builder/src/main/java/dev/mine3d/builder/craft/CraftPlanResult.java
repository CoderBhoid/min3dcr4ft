package dev.mine3d.builder.craft;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public sealed interface CraftPlanResult
    permits CraftPlanResult.Ready, CraftPlanResult.MissingIngredients, CraftPlanResult.UnknownRecipe {

    record Ready(CraftPlan plan) implements CraftPlanResult {
        public Ready {
            Objects.requireNonNull(plan, "plan");
        }
    }

    record MissingIngredients(
        String outputItemId,
        int requestedCount,
        int craftsNeeded,
        boolean requiresTable,
        Map<String, Integer> missing
    ) implements CraftPlanResult {
        public MissingIngredients {
            outputItemId = CraftIngredient.normalizeItemId(outputItemId);
            if (requestedCount < 1) {
                throw new IllegalArgumentException("requestedCount must be >= 1: " + requestedCount);
            }
            if (craftsNeeded < 1) {
                throw new IllegalArgumentException("craftsNeeded must be >= 1: " + craftsNeeded);
            }
            Objects.requireNonNull(missing, "missing");
            TreeMap<String, Integer> sorted = new TreeMap<>();
            for (Map.Entry<String, Integer> entry : missing.entrySet()) {
                String key = Objects.requireNonNull(entry.getKey(), "missing key");
                if (key.isBlank()) {
                    throw new IllegalArgumentException("missing key must not be blank");
                }
                int qty = Objects.requireNonNull(entry.getValue(), "missing quantity");
                if (qty < 1) {
                    throw new IllegalArgumentException("missing quantity must be >= 1 for " + key + ": " + qty);
                }
                sorted.merge(key, qty, Integer::sum);
            }
            missing = Collections.unmodifiableMap(sorted);
        }
    }

    record UnknownRecipe(String outputItemId) implements CraftPlanResult {
        public UnknownRecipe {
            outputItemId = CraftIngredient.normalizeItemId(outputItemId);
        }
    }
}
