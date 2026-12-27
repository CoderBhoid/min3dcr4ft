package dev.mine3d.builder.craft;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

public final class SurvivalCraftPlanner {
    private static final CraftIngredient PLANKS = new CraftIngredient.Tag("planks");
    private static final CraftIngredient STONE_TOOLS = new CraftIngredient.Tag("stone_tool_materials");
    private static final CraftIngredient COALS = new CraftIngredient.Tag("coals");
    private static final CraftIngredient STICK = new CraftIngredient.Exact("minecraft:stick");
    private static final CraftIngredient OAK_PLANKS = new CraftIngredient.Exact("minecraft:oak_planks");
    private static final CraftIngredient SPRUCE_PLANKS = new CraftIngredient.Exact("minecraft:spruce_planks");
    private static final CraftIngredient COBBLESTONE = new CraftIngredient.Exact("minecraft:cobblestone");
    private static final CraftIngredient IRON_INGOT = new CraftIngredient.Exact("minecraft:iron_ingot");
    private static final CraftIngredient WHEAT = new CraftIngredient.Exact("minecraft:wheat");
    private static final CraftIngredient WHITE_WOOL = new CraftIngredient.Exact("minecraft:white_wool");

    private static final Comparator<SlotAssignment> SLOT_ORDER =
        Comparator.comparingInt(SlotAssignment::row).thenComparingInt(SlotAssignment::col);

    private static final Map<String, CraftRecipe> RECIPES = buildRegistry();
    private static final Set<String> KNOWN_OUTPUTS = Collections.unmodifiableSet(RECIPES.keySet());

    private record GridSlot(int row, int col, CraftIngredient ingredient) {
    }

    private SurvivalCraftPlanner() {
    }

    private static Map<String, CraftRecipe> buildRegistry() {
        TreeMap<String, CraftRecipe> map = new TreeMap<>();

        // Planks (1x1 shapeless, strictly matching wood variant)
        registerPlanks(map, "oak", "oak_logs", 4);
        registerPlanks(map, "spruce", "spruce_logs", 4);
        registerPlanks(map, "birch", "birch_logs", 4);
        registerPlanks(map, "jungle", "jungle_logs", 4);
        registerPlanks(map, "acacia", "acacia_logs", 4);
        registerPlanks(map, "dark_oak", "dark_oak_logs", 4);
        registerPlanks(map, "mangrove", "mangrove_logs", 4);
        registerPlanks(map, "cherry", "cherry_logs", 4);
        registerPlanks(map, "pale_oak", "pale_oak_logs", 4);
        registerPlanks(map, "crimson", "crimson_stems", 4);
        registerPlanks(map, "warped", "warped_stems", 4);
        registerPlanks(map, "bamboo", "bamboo_blocks", 2);

        // 2x2 recipes
        register(map, shaped("stick", "minecraft:stick", 4, 1, 2,
            PLANKS,
            PLANKS
        ));
        register(map, shaped("crafting_table", "minecraft:crafting_table", 1, 2, 2,
            PLANKS, PLANKS,
            PLANKS, PLANKS
        ));
        register(map, shaped("torch", "minecraft:torch", 4, 1, 2,
            COALS,
            STICK
        ));

        // 3x3 functional & building recipes
        register(map, shaped("chest", "minecraft:chest", 1, 3, 3,
            PLANKS, PLANKS, PLANKS,
            PLANKS, null, PLANKS,
            PLANKS, PLANKS, PLANKS
        ));
        register(map, shaped("furnace", "minecraft:furnace", 1, 3, 3,
            COBBLESTONE, COBBLESTONE, COBBLESTONE,
            COBBLESTONE, null, COBBLESTONE,
            COBBLESTONE, COBBLESTONE, COBBLESTONE
        ));
        register(map, shaped("ladder", "minecraft:ladder", 3, 3, 3,
            STICK, null, STICK,
            STICK, STICK, STICK,
            STICK, null, STICK
        ));
        register(map, shaped("oak_door", "minecraft:oak_door", 3, 2, 3,
            OAK_PLANKS, OAK_PLANKS,
            OAK_PLANKS, OAK_PLANKS,
            OAK_PLANKS, OAK_PLANKS
        ));
        register(map, shaped("spruce_door", "minecraft:spruce_door", 3, 2, 3,
            SPRUCE_PLANKS, SPRUCE_PLANKS,
            SPRUCE_PLANKS, SPRUCE_PLANKS,
            SPRUCE_PLANKS, SPRUCE_PLANKS
        ));
        register(map, shaped("oak_stairs", "minecraft:oak_stairs", 4, 3, 3,
            OAK_PLANKS, null, null,
            OAK_PLANKS, OAK_PLANKS, null,
            OAK_PLANKS, OAK_PLANKS, OAK_PLANKS
        ));
        register(map, shaped("spruce_stairs", "minecraft:spruce_stairs", 4, 3, 3,
            SPRUCE_PLANKS, null, null,
            SPRUCE_PLANKS, SPRUCE_PLANKS, null,
            SPRUCE_PLANKS, SPRUCE_PLANKS, SPRUCE_PLANKS
        ));
        register(map, shaped("cobblestone_stairs", "minecraft:cobblestone_stairs", 4, 3, 3,
            COBBLESTONE, null, null,
            COBBLESTONE, COBBLESTONE, null,
            COBBLESTONE, COBBLESTONE, COBBLESTONE
        ));
        register(map, shaped("oak_slab", "minecraft:oak_slab", 6, 3, 1,
            OAK_PLANKS, OAK_PLANKS, OAK_PLANKS
        ));
        register(map, shaped("spruce_slab", "minecraft:spruce_slab", 6, 3, 1,
            SPRUCE_PLANKS, SPRUCE_PLANKS, SPRUCE_PLANKS
        ));
        register(map, shaped("cobblestone_slab", "minecraft:cobblestone_slab", 6, 3, 1,
            COBBLESTONE, COBBLESTONE, COBBLESTONE
        ));
        register(map, shaped("bread", "minecraft:bread", 1, 3, 1,
            WHEAT, WHEAT, WHEAT
        ));
        register(map, shaped("white_bed", "minecraft:white_bed", 1, 3, 2,
            WHITE_WOOL, WHITE_WOOL, WHITE_WOOL,
            PLANKS, PLANKS, PLANKS
        ));

        // Tools
        registerToolSet(map, "wooden", PLANKS);
        registerToolSet(map, "stone", STONE_TOOLS);
        registerToolSet(map, "iron", IRON_INGOT);

        return Collections.unmodifiableMap(map);
    }

    private static void registerPlanks(Map<String, CraftRecipe> map, String wood, String tagName, int outputCount) {
        String outputId = "minecraft:" + wood + "_planks";
        register(map, new CraftRecipe(
            wood + "_planks",
            outputId,
            outputCount,
            1,
            1,
            true,
            List.of(new CraftIngredient.Tag(tagName))
        ));
    }

    private static void registerToolSet(Map<String, CraftRecipe> map, String tier, CraftIngredient material) {
        register(map, shaped(tier + "_pickaxe", "minecraft:" + tier + "_pickaxe", 1, 3, 3,
            material, material, material,
            null, STICK, null,
            null, STICK, null
        ));
        register(map, shaped(tier + "_axe", "minecraft:" + tier + "_axe", 1, 2, 3,
            material, material,
            material, STICK,
            null, STICK
        ));
        register(map, shaped(tier + "_shovel", "minecraft:" + tier + "_shovel", 1, 1, 3,
            material,
            STICK,
            STICK
        ));
        register(map, shaped(tier + "_sword", "minecraft:" + tier + "_sword", 1, 1, 3,
            material,
            material,
            STICK
        ));
    }

    private static CraftRecipe shaped(
        String id,
        String outputItemId,
        int outputCount,
        int width,
        int height,
        CraftIngredient... cells
    ) {
        return new CraftRecipe(id, outputItemId, outputCount, width, height, false, Arrays.asList(cells));
    }

    private static void register(Map<String, CraftRecipe> map, CraftRecipe recipe) {
        CraftRecipe prev = map.put(recipe.outputItemId(), recipe);
        if (prev != null) {
            throw new IllegalStateException("Duplicate recipe output: " + recipe.outputItemId());
        }
    }

    public static Set<String> knownRecipeOutputs() {
        return KNOWN_OUTPUTS;
    }

    public static Optional<CraftRecipe> findRecipe(String targetItemId) {
        String normalized = CraftIngredient.normalizeItemId(targetItemId);
        return Optional.ofNullable(RECIPES.get(normalized));
    }

    public static CraftPlanResult plan(String targetItemId, int count, Map<String, Integer> inventoryCounts) {
        if (count < 1) {
            throw new IllegalArgumentException("count must be >= 1: " + count);
        }
        Objects.requireNonNull(inventoryCounts, "inventoryCounts");
        String normalizedTarget = CraftIngredient.normalizeItemId(targetItemId);
        Optional<CraftRecipe> recipeOpt = Optional.ofNullable(RECIPES.get(normalizedTarget));
        if (recipeOpt.isEmpty()) {
            return new CraftPlanResult.UnknownRecipe(normalizedTarget);
        }

        CraftRecipe recipe = recipeOpt.get();
        int craftsNeeded = Math.toIntExact(((long) count + recipe.outputCount() - 1L) / recipe.outputCount());
        int totalOutput = Math.multiplyExact(craftsNeeded, recipe.outputCount());
        boolean requiresTable = recipe.requiresCraftingTable();

        TreeMap<String, Integer> available = normalizeInventory(inventoryCounts);
        List<GridSlot> exactSlots = new ArrayList<>();
        List<GridSlot> tagSlots = new ArrayList<>();
        List<CraftIngredient> grid = recipe.grid();
        for (int r = 0; r < recipe.height(); r++) {
            for (int c = 0; c < recipe.width(); c++) {
                CraftIngredient ingredient = grid.get(r * recipe.width() + c);
                if (ingredient == null) {
                    continue;
                }
                GridSlot slot = new GridSlot(r, c, ingredient);
                if (ingredient instanceof CraftIngredient.Exact) {
                    exactSlots.add(slot);
                } else {
                    tagSlots.add(slot);
                }
            }
        }

        List<SlotAssignment> assignments = new ArrayList<>(exactSlots.size() + tagSlots.size());
        TreeMap<String, Integer> consumed = new TreeMap<>();
        Map<String, List<GridSlot>> unfulfilledByKey = new LinkedHashMap<>();

        // Allocate exact slots before tag slots so tags never consume reserved exact items.
        for (GridSlot slot : exactSlots) {
            assignSlot(slot, craftsNeeded, available, assignments, consumed, unfulfilledByKey);
        }
        for (GridSlot slot : tagSlots) {
            assignSlot(slot, craftsNeeded, available, assignments, consumed, unfulfilledByKey);
        }

        if (!unfulfilledByKey.isEmpty()) {
            TreeMap<String, Integer> missing = computeMissing(unfulfilledByKey, craftsNeeded, available);
            return new CraftPlanResult.MissingIngredients(
                recipe.outputItemId(),
                count,
                craftsNeeded,
                requiresTable,
                missing
            );
        }

        assignments.sort(SLOT_ORDER);
        return new CraftPlanResult.Ready(new CraftPlan(
            recipe,
            craftsNeeded,
            totalOutput,
            requiresTable,
            assignments,
            consumed
        ));
    }

    private static TreeMap<String, Integer> normalizeInventory(Map<String, Integer> inventoryCounts) {
        TreeMap<String, Integer> normalized = new TreeMap<>();
        for (Map.Entry<String, Integer> entry : inventoryCounts.entrySet()) {
            String itemId = CraftIngredient.normalizeItemId(entry.getKey());
            int qty = Objects.requireNonNull(entry.getValue(), "inventory quantity");
            if (qty < 0) {
                throw new IllegalArgumentException("Negative inventory quantity for " + itemId + ": " + qty);
            }
            if (qty > 0) {
                normalized.merge(itemId, qty, Math::addExact);
            }
        }
        return normalized;
    }

    private static void assignSlot(
        GridSlot slot,
        int craftsNeeded,
        TreeMap<String, Integer> available,
        List<SlotAssignment> assignments,
        TreeMap<String, Integer> consumed,
        Map<String, List<GridSlot>> unfulfilledByKey
    ) {
        String bestItem = null;
        int bestCount = -1;
        for (Map.Entry<String, Integer> entry : available.entrySet()) {
            int qty = entry.getValue();
            if (qty < craftsNeeded || !slot.ingredient().matches(entry.getKey())) {
                continue;
            }
            if (qty > bestCount) {
                bestCount = qty;
                bestItem = entry.getKey();
            }
        }
        if (bestItem == null) {
            unfulfilledByKey
                .computeIfAbsent(slot.ingredient().displayName(), ignored -> new ArrayList<>())
                .add(slot);
            return;
        }
        int remaining = bestCount - craftsNeeded;
        if (remaining == 0) {
            available.remove(bestItem);
        } else {
            available.put(bestItem, remaining);
        }
        assignments.add(new SlotAssignment(slot.row(), slot.col(), bestItem, craftsNeeded));
        consumed.merge(bestItem, craftsNeeded, Math::addExact);
    }

    private static TreeMap<String, Integer> computeMissing(
        Map<String, List<GridSlot>> unfulfilledByKey,
        int craftsNeeded,
        TreeMap<String, Integer> remainingAvailable
    ) {
        TreeMap<String, Integer> missing = new TreeMap<>();
        TreeMap<String, Integer> pool = new TreeMap<>(remainingAvailable);
        for (Map.Entry<String, List<GridSlot>> entry : unfulfilledByKey.entrySet()) {
            String key = entry.getKey();
            List<GridSlot> slots = entry.getValue();
            CraftIngredient ingredient = slots.get(0).ingredient();
            int needed = Math.multiplyExact(slots.size(), craftsNeeded);
            int totalMatching = 0;
            for (Map.Entry<String, Integer> stock : pool.entrySet()) {
                if (ingredient.matches(stock.getKey())) {
                    totalMatching += stock.getValue();
                }
            }
            if (totalMatching < needed) {
                missing.put(key, needed - totalMatching);
                continue;
            }
            // Enough total items exist across stacks, but no single stack fits craftsNeeded per slot.
            int deficit = 0;
            for (int i = 0; i < slots.size(); i++) {
                String bestItem = null;
                int bestQty = 0;
                for (Map.Entry<String, Integer> stock : pool.entrySet()) {
                    if (stock.getValue() > bestQty && ingredient.matches(stock.getKey())) {
                        bestQty = stock.getValue();
                        bestItem = stock.getKey();
                    }
                }
                if (bestItem != null) {
                    pool.remove(bestItem);
                }
                deficit = Math.addExact(deficit, Math.max(1, craftsNeeded - bestQty));
            }
            missing.put(key, deficit);
        }
        return missing;
    }
}
