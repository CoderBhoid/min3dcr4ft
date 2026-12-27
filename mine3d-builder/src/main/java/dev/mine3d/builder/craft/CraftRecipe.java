package dev.mine3d.builder.craft;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public record CraftRecipe(
    String id,
    String outputItemId,
    int outputCount,
    int width,
    int height,
    boolean shapeless,
    List<CraftIngredient> grid
) {
    public CraftRecipe {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
        outputItemId = CraftIngredient.normalizeItemId(outputItemId);
        if (outputCount < 1) {
            throw new IllegalArgumentException("outputCount must be >= 1: " + outputCount);
        }
        if (width < 1 || width > 3) {
            throw new IllegalArgumentException("width must be in 1..3: " + width);
        }
        if (height < 1 || height > 3) {
            throw new IllegalArgumentException("height must be in 1..3: " + height);
        }
        Objects.requireNonNull(grid, "grid");
        if (grid.size() != width * height) {
            throw new IllegalArgumentException(
                "grid size " + grid.size() + " does not match " + width + "x" + height
            );
        }
        boolean hasIngredient = false;
        for (CraftIngredient ingredient : grid) {
            if (ingredient != null) {
                hasIngredient = true;
                break;
            }
        }
        if (!hasIngredient) {
            throw new IllegalArgumentException("recipe grid must contain at least one ingredient: " + id);
        }
        grid = Collections.unmodifiableList(new ArrayList<>(grid));
    }

    public boolean requiresCraftingTable() {
        return width > 2 || height > 2;
    }
}
