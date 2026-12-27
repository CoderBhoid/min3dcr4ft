package dev.mine3d.body;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BestToolSelectorTest {
    private static final int HOTBAR_SIZE = 9;

    @Test
    void returnsMinusOneForNullOrEmptyCandidates() {
        assertEquals(-1, BestToolSelector.selectBestSlot(null, 1.5f, HOTBAR_SIZE));
        assertEquals(-1, BestToolSelector.selectBestSlot(List.of(), 1.5f, HOTBAR_SIZE));
        assertEquals(-1, BestToolSelector.selectBestSlot(null, 0.0f, HOTBAR_SIZE, true));
        assertEquals(-1, BestToolSelector.selectBestSlot(List.of(), 0.0f, HOTBAR_SIZE, true));
    }

    @Test
    void prefersShovelOverHandOnDirt() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "", 1.0f, true, false, 0),
            new ToolCandidate(1, "minecraft:iron_shovel", 6.0f, true, true, 120),
            new ToolCandidate(2, "minecraft:iron_pickaxe", 1.0f, true, true, 200)
        );
        assertEquals(1, BestToolSelector.selectBestSlot(candidates, 0.5f, HOTBAR_SIZE));
    }

    @Test
    void prefersPickaxeOverShovelOnCobblestone() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:iron_shovel", 1.0f, false, true, 120),
            new ToolCandidate(1, "minecraft:stone_pickaxe", 4.0f, true, true, 80),
            new ToolCandidate(2, "", 1.0f, false, false, 0)
        );
        assertEquals(1, BestToolSelector.selectBestSlot(candidates, 2.0f, HOTBAR_SIZE, true));
        assertEquals(1, BestToolSelector.selectBestSlot(candidates, 2.0f, HOTBAR_SIZE));
    }

    @Test
    void prefersCorrectForDropsOverFasterIncorrectTool() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:diamond_sword", 1.5f, false, true, 500),
            new ToolCandidate(1, "minecraft:stone_pickaxe", 4.0f, true, true, 40)
        );
        assertEquals(1, BestToolSelector.selectBestSlot(candidates, 2.0f, HOTBAR_SIZE));
    }

    @Test
    void prefersAxeOverHandOnOakPlanks() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "", 1.0f, true, false, 0),
            new ToolCandidate(4, "minecraft:wooden_axe", 2.0f, true, true, 30)
        );
        assertEquals(4, BestToolSelector.selectBestSlot(candidates, 2.0f, HOTBAR_SIZE));
    }

    @Test
    void prefersHigherEfficiencySpeedOverUnenchantedTool() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:iron_pickaxe", 6.0f, true, true, 240),
            new ToolCandidate(12, "minecraft:iron_pickaxe", 12.0f, true, true, 100)
        );
        assertEquals(12, BestToolSelector.selectBestSlot(candidates, 1.5f, HOTBAR_SIZE, true));
    }

    @Test
    void zeroHardnessSkipsDamageableToolsAndPrefersEmptyHand() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:diamond_pickaxe", 8.0f, true, true, 1000),
            new ToolCandidate(1, "minecraft:cobblestone", 1.0f, false, false, 0),
            new ToolCandidate(15, "", 1.0f, false, false, 0)
        );
        assertEquals(15, BestToolSelector.selectBestSlot(candidates, 0.0f, HOTBAR_SIZE));
    }

    @Test
    void zeroHardnessPrefersHotbarNonDamageableAndLowerSlotWhenNoEmptyHand() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:iron_sword", 1.5f, true, true, 200),
            new ToolCandidate(10, "minecraft:dirt", 1.0f, false, false, 0),
            new ToolCandidate(5, "minecraft:cobblestone", 1.0f, false, false, 0),
            new ToolCandidate(3, "minecraft:oak_planks", 1.0f, false, false, 0)
        );
        assertEquals(3, BestToolSelector.selectBestSlot(candidates, 0.0f, HOTBAR_SIZE));
    }

    @Test
    void zeroHardnessWhenAllDamageablePicksHighestDurabilityThenHotbarThenLowerSlot() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:wooden_pickaxe", 2.0f, true, true, 10),
            new ToolCandidate(12, "minecraft:iron_pickaxe", 6.0f, true, true, 200),
            new ToolCandidate(6, "minecraft:stone_shovel", 4.0f, true, true, 200),
            new ToolCandidate(4, "minecraft:stone_pickaxe", 4.0f, true, true, 200)
        );
        assertEquals(4, BestToolSelector.selectBestSlot(candidates, 0.0f, HOTBAR_SIZE));
    }

    @Test
    void negativeAndNonFiniteHardnessSkipDamageableTools() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:netherite_pickaxe", 9.0f, true, true, 2000),
            new ToolCandidate(2, "minecraft:stone", 1.0f, false, false, 0),
            new ToolCandidate(3, "", 1.0f, false, false, 0)
        );
        assertEquals(3, BestToolSelector.selectBestSlot(candidates, -1.0f, HOTBAR_SIZE));
        assertEquals(3, BestToolSelector.selectBestSlot(candidates, Float.POSITIVE_INFINITY, HOTBAR_SIZE));
        assertEquals(3, BestToolSelector.selectBestSlot(candidates, Float.NaN, HOTBAR_SIZE));
    }

    @Test
    void noEffectiveToolPicksEmptyHandOverShovelOnCobblestone() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:iron_shovel", 1.0f, false, true, 200),
            new ToolCandidate(1, "minecraft:dirt", 1.0f, false, false, 0),
            new ToolCandidate(7, "", 1.0f, false, false, 0)
        );
        assertEquals(7, BestToolSelector.selectBestSlot(candidates, 2.0f, HOTBAR_SIZE));
    }

    @Test
    void requiresCorrectToolSkipsFastWrongToolWhenNoCorrectToolExists() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:stone_pickaxe", 4.0f, false, true, 100),
            new ToolCandidate(2, "", 1.0f, false, false, 0)
        );
        assertEquals(2, BestToolSelector.selectBestSlot(candidates, 3.0f, HOTBAR_SIZE, true));
        assertEquals(0, BestToolSelector.selectBestSlot(candidates, 3.0f, HOTBAR_SIZE, false));
    }

    @Test
    void avoidsDurabilityOneToolWhenHealthyEqualSpeedToolExists() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(0, "minecraft:iron_pickaxe", 6.0f, true, true, 1),
            new ToolCandidate(14, "minecraft:iron_pickaxe", 6.0f, true, true, 50)
        );
        assertEquals(14, BestToolSelector.selectBestSlot(candidates, 1.5f, HOTBAR_SIZE));
    }

    @Test
    void prefersHotbarOverBackpackOnTie() {
        List<ToolCandidate> candidates = List.of(
            new ToolCandidate(10, "minecraft:iron_pickaxe", 6.0f, true, true, 250),
            new ToolCandidate(8, "minecraft:iron_pickaxe", 6.0f, true, true, 120)
        );
        assertEquals(8, BestToolSelector.selectBestSlot(candidates, 1.5f, HOTBAR_SIZE));
    }

    @Test
    void breaksTieByHigherDurabilityThenLowerSlotAndPrefersNonDamageable() {
        List<ToolCandidate> damageableTie = List.of(
            new ToolCandidate(0, "minecraft:iron_pickaxe", 6.0f, true, true, 100),
            new ToolCandidate(5, "minecraft:iron_pickaxe", 6.0f, true, true, 200),
            new ToolCandidate(2, "minecraft:iron_pickaxe", 6.0f, true, true, 200)
        );
        assertEquals(2, BestToolSelector.selectBestSlot(damageableTie, 1.5f, HOTBAR_SIZE));

        List<ToolCandidate> unbreakableVsDamageable = List.of(
            new ToolCandidate(0, "minecraft:wooden_axe", 1.0f, true, true, 50),
            new ToolCandidate(1, "", 1.0f, true, false, 0)
        );
        assertEquals(1, BestToolSelector.selectBestSlot(unbreakableVsDamageable, 0.5f, HOTBAR_SIZE));
    }

    @Test
    void validatesArguments() {
        assertEquals("", new ToolCandidate(0, "", 0.0f, false, false, 0).itemId());
        assertThrows(IllegalArgumentException.class, () -> new ToolCandidate(-1, "", 1.0f, false, false, 0));
        assertThrows(NullPointerException.class, () -> new ToolCandidate(0, null, 1.0f, false, false, 0));
        assertThrows(IllegalArgumentException.class, () -> new ToolCandidate(0, "", -0.1f, false, false, 0));
        assertThrows(IllegalArgumentException.class, () -> new ToolCandidate(0, "", Float.NaN, false, false, 0));
        assertThrows(IllegalArgumentException.class, () -> new ToolCandidate(0, "", Float.POSITIVE_INFINITY, false, false, 0));
        assertThrows(IllegalArgumentException.class, () -> new ToolCandidate(0, "", 1.0f, false, true, -1));

        List<ToolCandidate> valid = List.of(new ToolCandidate(0, "", 1.0f, false, false, 0));
        assertThrows(IllegalArgumentException.class, () -> BestToolSelector.selectBestSlot(valid, 1.0f, -1));
        assertThrows(NullPointerException.class, () -> BestToolSelector.selectBestSlot(Arrays.asList((ToolCandidate) null), 1.0f, HOTBAR_SIZE));
    }
}
