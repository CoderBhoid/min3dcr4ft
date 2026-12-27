package dev.mine3d.builder.craft;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurvivalCraftPlannerTest {
    @Test
    void plansTwoByTwoRecipes() {
        CraftPlanResult planksRes = SurvivalCraftPlanner.plan(
            "minecraft:oak_planks", 1, Map.of("minecraft:oak_log", 1)
        );
        CraftPlan planks = assertInstanceOf(CraftPlanResult.Ready.class, planksRes).plan();
        assertFalse(planks.requiresTable());
        assertEquals(1, planks.craftsNeeded());
        assertEquals(4, planks.totalOutput());
        assertEquals(List.of(new SlotAssignment(0, 0, "minecraft:oak_log", 1)), planks.assignments());
        assertEquals(Map.of("minecraft:oak_log", 1), planks.consumedItems());

        CraftPlanResult strippedWoodRes = SurvivalCraftPlanner.plan(
            "minecraft:oak_planks", 4, Map.of("minecraft:stripped_oak_wood", 1)
        );
        CraftPlan strippedWood = assertInstanceOf(CraftPlanResult.Ready.class, strippedWoodRes).plan();
        assertEquals(Map.of("minecraft:stripped_oak_wood", 1), strippedWood.consumedItems());

        // Spruce planks must reject oak logs
        CraftPlanResult wrongWood = SurvivalCraftPlanner.plan(
            "minecraft:spruce_planks", 1, Map.of("minecraft:oak_log", 4)
        );
        CraftPlanResult.MissingIngredients wrongMissing =
            assertInstanceOf(CraftPlanResult.MissingIngredients.class, wrongWood);
        assertFalse(wrongMissing.requiresTable());
        assertEquals(Map.of("tag:spruce_logs", 1), wrongMissing.missing());

        // Stick from mixed planks
        CraftPlanResult stickRes = SurvivalCraftPlanner.plan(
            "minecraft:stick", 4, Map.of("minecraft:oak_planks", 1, "minecraft:birch_planks", 1)
        );
        CraftPlan stick = assertInstanceOf(CraftPlanResult.Ready.class, stickRes).plan();
        assertFalse(stick.requiresTable());
        assertEquals(1, stick.craftsNeeded());
        assertEquals(4, stick.totalOutput());
        assertEquals(2, stick.assignments().size());
        assertEquals(Map.of("minecraft:birch_planks", 1, "minecraft:oak_planks", 1), stick.consumedItems());

        // Crafting table splits mixed planks across slots when one stack is insufficient
        CraftPlanResult tableRes = SurvivalCraftPlanner.plan(
            "minecraft:crafting_table", 1, Map.of("minecraft:oak_planks", 2, "minecraft:birch_planks", 2)
        );
        CraftPlan table = assertInstanceOf(CraftPlanResult.Ready.class, tableRes).plan();
        assertFalse(table.requiresTable());
        assertEquals(4, table.assignments().size());
        assertEquals(Map.of("minecraft:birch_planks", 2, "minecraft:oak_planks", 2), table.consumedItems());
        assertTrue(table.assignments().stream().allMatch(s -> s.countPerSlot() == 1));

        // Torch with coal and with charcoal
        CraftPlan coalTorch = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:torch", 4, Map.of("minecraft:coal", 1, "minecraft:stick", 1))
        ).plan();
        assertFalse(coalTorch.requiresTable());
        assertEquals(Map.of("minecraft:coal", 1, "minecraft:stick", 1), coalTorch.consumedItems());

        CraftPlan charcoalTorch = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:torch", 4, Map.of("minecraft:charcoal", 1, "minecraft:stick", 1))
        ).plan();
        assertEquals(Map.of("minecraft:charcoal", 1, "minecraft:stick", 1), charcoalTorch.consumedItems());
    }

    @Test
    void plansThreeByThreeRecipesAndToolVariants() {
        CraftPlan stonePickCoal = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan(
                "minecraft:stone_pickaxe", 1,
                Map.of("minecraft:cobblestone", 3, "minecraft:stick", 2)
            )
        ).plan();
        assertTrue(stonePickCoal.requiresTable());
        assertEquals(Map.of("minecraft:cobblestone", 3, "minecraft:stick", 2), stonePickCoal.consumedItems());
        assertEquals(5, stonePickCoal.assignments().size());

        CraftPlan stonePickDeepslate = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan(
                "minecraft:stone_pickaxe", 1,
                Map.of("minecraft:cobbled_deepslate", 3, "minecraft:stick", 2)
            )
        ).plan();
        assertEquals(Map.of("minecraft:cobbled_deepslate", 3, "minecraft:stick", 2), stonePickDeepslate.consumedItems());

        CraftPlan ironPick = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan(
                "minecraft:iron_pickaxe", 1,
                Map.of("minecraft:iron_ingot", 3, "minecraft:stick", 2)
            )
        ).plan();
        assertTrue(ironPick.requiresTable());
        assertEquals(Map.of("minecraft:iron_ingot", 3, "minecraft:stick", 2), ironPick.consumedItems());

        CraftPlan chest = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:chest", 1, Map.of("minecraft:oak_planks", 8))
        ).plan();
        assertTrue(chest.requiresTable());
        assertEquals(8, chest.assignments().size());
        assertFalse(chest.assignments().stream().anyMatch(s -> s.row() == 1 && s.col() == 1));

        CraftPlan furnace = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:furnace", 1, Map.of("minecraft:cobblestone", 8))
        ).plan();
        assertTrue(furnace.requiresTable());
        assertEquals(8, furnace.assignments().size());

        CraftPlan ladder = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:ladder", 3, Map.of("minecraft:stick", 7))
        ).plan();
        assertTrue(ladder.requiresTable());
        assertEquals(3, ladder.totalOutput());
        assertEquals(7, ladder.assignments().size());

        CraftPlan oakDoor = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:oak_door", 3, Map.of("minecraft:oak_planks", 6))
        ).plan();
        assertTrue(oakDoor.requiresTable());
        assertEquals(3, oakDoor.totalOutput());
        assertEquals(6, oakDoor.assignments().size());

        CraftPlan oakStairs = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:oak_stairs", 4, Map.of("minecraft:oak_planks", 6))
        ).plan();
        assertTrue(oakStairs.requiresTable());
        assertEquals(4, oakStairs.totalOutput());
        assertEquals(6, oakStairs.assignments().size());

        CraftPlan oakSlab = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:oak_slab", 6, Map.of("minecraft:oak_planks", 3))
        ).plan();
        assertTrue(oakSlab.requiresTable());
        assertEquals(6, oakSlab.totalOutput());
        assertEquals(3, oakSlab.assignments().size());

        CraftPlan bread = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:bread", 1, Map.of("minecraft:wheat", 3))
        ).plan();
        assertTrue(bread.requiresTable());
        assertEquals(Map.of("minecraft:wheat", 3), bread.consumedItems());

        CraftPlan bed = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan(
                "minecraft:white_bed", 1,
                Map.of("minecraft:white_wool", 3, "minecraft:spruce_planks", 3)
            )
        ).plan();
        assertTrue(bed.requiresTable());
        assertEquals(Map.of("minecraft:spruce_planks", 3, "minecraft:white_wool", 3), bed.consumedItems());
    }

    @Test
    void computesMultiBatchAndPrefersLargestStack() {
        CraftPlan planks = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan("minecraft:oak_planks", 5, Map.of("minecraft:oak_log", 2))
        ).plan();
        assertEquals(2, planks.craftsNeeded());
        assertEquals(8, planks.totalOutput());
        assertEquals(Map.of("minecraft:oak_log", 2), planks.consumedItems());

        CraftPlan sticks = assertInstanceOf(
            CraftPlanResult.Ready.class,
            SurvivalCraftPlanner.plan(
                "minecraft:stick", 9,
                Map.of("minecraft:oak_planks", 2, "minecraft:spruce_planks", 10)
            )
        ).plan();
        assertEquals(3, sticks.craftsNeeded());
        assertEquals(12, sticks.totalOutput());
        assertEquals(Map.of("minecraft:spruce_planks", 6), sticks.consumedItems());
        assertTrue(sticks.assignments().stream().allMatch(s -> s.itemId().equals("minecraft:spruce_planks") && s.countPerSlot() == 3));
    }

    @Test
    void reportsExactMissingDeficitsAndUnknownRecipes() {
        CraftPlanResult missingRes = SurvivalCraftPlanner.plan(
            "minecraft:stone_pickaxe", 2,
            Map.of("minecraft:cobblestone", 2, "minecraft:stick", 1)
        );
        CraftPlanResult.MissingIngredients missing =
            assertInstanceOf(CraftPlanResult.MissingIngredients.class, missingRes);
        assertEquals("minecraft:stone_pickaxe", missing.outputItemId());
        assertEquals(2, missing.requestedCount());
        assertEquals(2, missing.craftsNeeded());
        assertTrue(missing.requiresTable());
        assertEquals(Map.of("minecraft:stick", 3, "tag:stone_tool_materials", 4), missing.missing());

        // Fragmented stacks across a multi-batch craft cannot fit uniformly in one grid
        CraftPlanResult fragmented = SurvivalCraftPlanner.plan(
            "minecraft:crafting_table", 2,
            Map.of("minecraft:oak_planks", 3, "minecraft:birch_planks", 5)
        );
        CraftPlanResult.MissingIngredients fragMissing =
            assertInstanceOf(CraftPlanResult.MissingIngredients.class, fragmented);
        assertEquals(Map.of("tag:planks", 1), fragMissing.missing());

        CraftPlanResult unknownRes = SurvivalCraftPlanner.plan("minecraft:diamond_block", 1, Map.of());
        CraftPlanResult.UnknownRecipe unknown = assertInstanceOf(CraftPlanResult.UnknownRecipe.class, unknownRes);
        assertEquals("minecraft:diamond_block", unknown.outputItemId());
    }

    @Test
    void validatesInputsAndTagMatching() {
        assertThrows(IllegalArgumentException.class, () -> SurvivalCraftPlanner.plan("minecraft:stick", 0, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new CraftIngredient.Tag("not_a_tag"));
        assertThrows(IllegalArgumentException.class, () -> new CraftIngredient.Exact(" "));
        assertThrows(IllegalArgumentException.class, () -> new SlotAssignment(3, 0, "minecraft:stick", 1));

        CraftIngredient logs = new CraftIngredient.Tag("logs");
        assertTrue(logs.matches("minecraft:oak_log"));
        assertTrue(logs.matches("minecraft:stripped_oak_log"));
        assertTrue(logs.matches("minecraft:dark_oak_wood"));
        assertTrue(logs.matches("minecraft:crimson_stem"));
        assertTrue(logs.matches("minecraft:warped_hyphae"));
        assertTrue(logs.matches("oak_log"));
        assertFalse(logs.matches("minecraft:oak_planks"));
        assertFalse(logs.matches("minecraft:_log"));
        assertFalse(logs.matches("minecraft:stripped__log"));

        CraftIngredient wool = new CraftIngredient.Tag("wool");
        assertTrue(wool.matches("minecraft:white_wool"));
        assertTrue(wool.matches("minecraft:light_blue_wool"));
        assertFalse(wool.matches("minecraft:_wool"));

        CraftIngredient planks = new CraftIngredient.Tag("planks");
        assertTrue(planks.matches("minecraft:pale_oak_planks"));
        assertTrue(planks.matches("minecraft:bamboo_planks"));
        assertFalse(planks.matches("minecraft:fake_planks"));

        CraftIngredient stone = new CraftIngredient.Tag("stone_tool_materials");
        assertTrue(stone.matches("minecraft:cobblestone"));
        assertTrue(stone.matches("minecraft:cobbled_deepslate"));
        assertTrue(stone.matches("minecraft:blackstone"));
        assertFalse(stone.matches("minecraft:stone"));

        Set<String> outputs = SurvivalCraftPlanner.knownRecipeOutputs();
        assertTrue(outputs.contains("minecraft:oak_planks"));
        assertTrue(outputs.contains("minecraft:pale_oak_planks"));
        assertTrue(outputs.contains("minecraft:crafting_table"));
        assertTrue(outputs.contains("minecraft:iron_sword"));
        assertTrue(SurvivalCraftPlanner.findRecipe("oak_slab").orElseThrow().requiresCraftingTable());
    }
}
