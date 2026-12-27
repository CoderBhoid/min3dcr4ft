package dev.mine3d.body;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BestArmorSelectorTest {
    @Test
    void returnsEmptyForMissingNullBlankOrUnmatchedInputs() {
        List<ArmorCandidate> candidates = List.of(
            new ArmorCandidate(0, "chest", "minecraft:iron_chestplate", 6.0, 0.0, 0.0, 200, true, false)
        );
        assertTrue(BestArmorSelector.selectBest(null, "chest").isEmpty());
        assertTrue(BestArmorSelector.selectBest(List.of(), "chest").isEmpty());
        assertTrue(BestArmorSelector.selectBest(candidates, null).isEmpty());
        assertTrue(BestArmorSelector.selectBest(candidates, "   ").isEmpty());
        assertTrue(BestArmorSelector.selectBest(candidates, "head").isEmpty());
    }

    @Test
    void matchesArmorSlotCaseInsensitively() {
        ArmorCandidate helmet = new ArmorCandidate(5, "HEAD", "minecraft:iron_helmet", 2.0, 0.0, 0.0, 120, true, false);
        assertEquals(Optional.of(helmet), BestArmorSelector.selectBest(List.of(helmet), "head"));
    }

    @Test
    void ranksByArmorThenToughnessThenKnockbackResistance() {
        ArmorCandidate iron = new ArmorCandidate(0, "chest", "minecraft:iron_chestplate", 6.0, 0.0, 0.0, 240, true, true);
        ArmorCandidate diamond = new ArmorCandidate(1, "chest", "minecraft:diamond_chestplate", 8.0, 2.0, 0.0, 500, true, false);
        ArmorCandidate netherite = new ArmorCandidate(2, "chest", "minecraft:netherite_chestplate", 8.0, 3.0, 0.1, 400, true, false);
        ArmorCandidate netheriteNoKb = new ArmorCandidate(3, "chest", "minecraft:custom_chestplate", 8.0, 3.0, 0.0, 600, true, false);

        assertEquals(Optional.of(netherite), BestArmorSelector.selectBest(List.of(iron, diamond, netherite, netheriteNoKb), "chest"));
        assertEquals(Optional.of(netheriteNoKb), BestArmorSelector.selectBest(List.of(iron, diamond, netheriteNoKb), "chest"));
        assertEquals(Optional.of(diamond), BestArmorSelector.selectBest(List.of(iron, diamond), "chest"));
    }

    @Test
    void avoidsDurabilityOnePieceWhenHealthyEqualStatsPieceExists() {
        ArmorCandidate nearlyBrokenEquipped = new ArmorCandidate(38, "chest", "minecraft:diamond_chestplate", 8.0, 2.0, 0.0, 1, true, true);
        ArmorCandidate healthyBackpack = new ArmorCandidate(12, "chest", "minecraft:diamond_chestplate", 8.0, 2.0, 0.0, 80, true, false);

        assertEquals(Optional.of(healthyBackpack), BestArmorSelector.selectBest(List.of(nearlyBrokenEquipped, healthyBackpack), "chest"));
    }

    @Test
    void prefersCurrentlyEquippedOnEqualStatsToAvoidPointlessSwaps() {
        ArmorCandidate equipped = new ArmorCandidate(38, "chest", "minecraft:diamond_chestplate", 8.0, 2.0, 0.0, 120, true, true);
        ArmorCandidate backpack = new ArmorCandidate(1, "chest", "minecraft:diamond_chestplate", 8.0, 2.0, 0.0, 500, true, false);

        assertEquals(Optional.of(equipped), BestArmorSelector.selectBest(List.of(backpack, equipped), "chest"));
    }

    @Test
    void breaksEqualTieByHigherDurabilityThenLowerSlotAndPrefersNonDamageable() {
        ArmorCandidate lowDur = new ArmorCandidate(0, "feet", "minecraft:iron_boots", 2.0, 0.0, 0.0, 50, true, false);
        ArmorCandidate highDurLater = new ArmorCandidate(4, "feet", "minecraft:iron_boots", 2.0, 0.0, 0.0, 150, true, false);
        ArmorCandidate highDurEarlier = new ArmorCandidate(2, "feet", "minecraft:iron_boots", 2.0, 0.0, 0.0, 150, true, false);

        assertEquals(Optional.of(highDurEarlier), BestArmorSelector.selectBest(List.of(lowDur, highDurLater, highDurEarlier), "feet"));

        ArmorCandidate unbreakable = new ArmorCandidate(9, "feet", "minecraft:iron_boots", 2.0, 0.0, 0.0, 0, false, false);
        assertEquals(Optional.of(unbreakable), BestArmorSelector.selectBest(List.of(highDurEarlier, unbreakable), "feet"));
    }

    @Test
    void validatesArguments() {
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(-1, "head", "minecraft:iron_helmet", 2.0, 0.0, 0.0, 10, true, false));
        assertThrows(NullPointerException.class, () -> new ArmorCandidate(0, null, "minecraft:iron_helmet", 2.0, 0.0, 0.0, 10, true, false));
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(0, " ", "minecraft:iron_helmet", 2.0, 0.0, 0.0, 10, true, false));
        assertThrows(NullPointerException.class, () -> new ArmorCandidate(0, "head", null, 2.0, 0.0, 0.0, 10, true, false));
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(0, "head", "", 2.0, 0.0, 0.0, 10, true, false));
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(0, "head", "minecraft:iron_helmet", -1.0, 0.0, 0.0, 10, true, false));
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(0, "head", "minecraft:iron_helmet", Double.NaN, 0.0, 0.0, 10, true, false));
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(0, "head", "minecraft:iron_helmet", 2.0, -0.1, 0.0, 10, true, false));
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(0, "head", "minecraft:iron_helmet", 2.0, Double.POSITIVE_INFINITY, 0.0, 10, true, false));
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(0, "head", "minecraft:iron_helmet", 2.0, 0.0, -0.1, 10, true, false));
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(0, "head", "minecraft:iron_helmet", 2.0, 0.0, Double.NaN, 10, true, false));
        assertThrows(IllegalArgumentException.class, () -> new ArmorCandidate(0, "head", "minecraft:iron_helmet", 2.0, 0.0, 0.0, -1, true, false));

        assertThrows(NullPointerException.class, () -> BestArmorSelector.selectBest(Arrays.asList((ArmorCandidate) null), "head"));
    }
}
