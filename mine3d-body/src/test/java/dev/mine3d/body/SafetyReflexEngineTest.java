package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;
import dev.mine3d.spatial.HazardKind;
import dev.mine3d.spatial.RelativeVec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafetyReflexEngineTest {
    private static final BlockPos3i ORIGIN = new BlockPos3i(10, 64, 10);
    private static final BlockPos3i STEP_NORTH = new BlockPos3i(10, 64, 9);

    private final SafetyReflexEngine engine = new SafetyReflexEngine(SafetyReflexConfig.defaults());

    private static BodySnapshot safeSnapshot() {
        return new BodySnapshot(
            ORIGIN,
            Facing.NORTH,
            20.0,
            20.0,
            20,
            300,
            300,
            false,
            false,
            false,
            false,
            false,
            0.0,
            STEP_NORTH,
            0,
            List.of(),
            100L
        );
    }

    private static BodySnapshot with(
        double health,
        int foodLevel,
        int airTicks,
        boolean underwater,
        boolean hasWaterBucket,
        boolean hasFeatherFalling,
        boolean hasFoodItem,
        boolean hasShield,
        double recentDamageTaken,
        int proposedDropDepth,
        List<HazardProbe> localHazards
    ) {
        return new BodySnapshot(
            ORIGIN,
            Facing.NORTH,
            health,
            20.0,
            foodLevel,
            airTicks,
            300,
            underwater,
            hasWaterBucket,
            hasFeatherFalling,
            hasFoodItem,
            hasShield,
            recentDamageTaken,
            STEP_NORTH,
            proposedDropDepth,
            localHazards,
            100L
        );
    }

    @Test
    void returnsAllowWhenSafe() {
        ReflexDecision decision = engine.evaluate(safeSnapshot(), List.of());
        assertInstanceOf(ReflexDecision.Allow.class, decision);
    }

    @ParameterizedTest
    @CsvSource({
        "LAVA, LAVA_OBSTRUCTION",
        "FIRE, FIRE_OBSTRUCTION",
        "CACTUS, CACTUS_OBSTRUCTION",
        "POWDERED_SNOW, POWDERED_SNOW_OBSTRUCTION"
    })
    void blocksImmediateFatalHazardsAtProposedStep(HazardKind kind, ReflexReason expectedReason) {
        BodySnapshot snapshot = with(
            20.0, 20, 300, false, false, false, false, false, 0.0, 0,
            List.of(new HazardProbe(STEP_NORTH, kind))
        );

        ReflexDecision.Override decision = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(snapshot, List.of())
        );
        assertEquals(ReflexAction.HALT_AND_DETOUR, decision.action());
        assertEquals(expectedReason, decision.reason());
        assertEquals(STEP_NORTH, decision.hazardPos());
        assertTrue(decision.suggestedDetour());
        assertEquals(new RelativeVec3(-1, 0, 0), decision.escapeVector());
    }

    @Test
    void blocksFatalHazardAtOccupiedPosition() {
        BodySnapshot snapshot = with(
            20.0, 20, 300, false, false, false, false, false, 0.0, 0,
            List.of(new HazardProbe(ORIGIN, HazardKind.FIRE))
        );

        ReflexDecision.Override decision = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(snapshot, List.of())
        );
        assertEquals(ReflexAction.HALT_AND_DETOUR, decision.action());
        assertEquals(ReflexReason.FIRE_OBSTRUCTION, decision.reason());
        assertEquals(ORIGIN, decision.hazardPos());
        assertTrue(decision.suggestedDetour());
    }

    @Test
    void blocksLethalDropWithoutMitigationAndAllowsWithWaterBucketOrFeatherFalling() {
        BodySnapshot unmitigated = with(
            20.0, 20, 300, false, false, false, false, false, 0.0, 4, List.of()
        );
        ReflexDecision.Override blocked = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(unmitigated, List.of())
        );
        assertEquals(ReflexAction.HALT_AND_DETOUR, blocked.action());
        assertEquals(ReflexReason.LETHAL_DROP, blocked.reason());
        assertEquals(STEP_NORTH, blocked.hazardPos());
        assertTrue(blocked.suggestedDetour());

        BodySnapshot safeDrop = with(
            20.0, 20, 300, false, false, false, false, false, 0.0, 3, List.of()
        );
        assertInstanceOf(ReflexDecision.Allow.class, engine.evaluate(safeDrop, List.of()));

        BodySnapshot withWater = with(
            20.0, 20, 300, false, true, false, false, false, 0.0, 12, List.of()
        );
        assertInstanceOf(ReflexDecision.Allow.class, engine.evaluate(withWater, List.of()));

        BodySnapshot withFeather = with(
            20.0, 20, 300, false, false, true, false, false, 0.0, 12, List.of()
        );
        assertInstanceOf(ReflexDecision.Allow.class, engine.evaluate(withFeather, List.of()));
    }

    @Test
    void surfacesOnLowUnderwaterAir() {
        BodySnapshot snapshot = with(
            20.0, 20, 60, true, false, false, false, false, 0.0, 0, List.of()
        );

        ReflexDecision.Override decision = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(snapshot, List.of())
        );
        assertEquals(ReflexAction.SURFACE_SWIM, decision.action());
        assertEquals(ReflexReason.DROWNING, decision.reason());
        assertEquals(ORIGIN, decision.hazardPos());
        assertFalse(decision.suggestedDetour());
        assertEquals(new RelativeVec3(0, 0, 1), decision.escapeVector());

        BodySnapshot enoughAir = with(
            20.0, 20, 61, true, false, false, false, false, 0.0, 0, List.of()
        );
        assertInstanceOf(ReflexDecision.Allow.class, engine.evaluate(enoughAir, List.of()));
    }

    @Test
    void fleesOrShieldsOnPrimedCreeperAudioPingWithOppositeHorizontalEscapeVector() {
        AudioThreat threat = new AudioThreat(
            "minecraft:entity.creeper.primed",
            new RelativeVec3(3, -1, 2),
            4.5,
            100L
        );

        BodySnapshot withoutShield = with(
            20.0, 20, 300, false, false, false, false, false, 0.0, 0, List.of()
        );
        ReflexDecision.Override flee = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(withoutShield, List.of(threat))
        );
        assertEquals(ReflexAction.FLEE_AWAY, flee.action());
        assertEquals(ReflexReason.CREEPER_PROXIMITY, flee.reason());
        assertTrue(flee.suggestedDetour());
        assertEquals(new RelativeVec3(-3, 1, 0), flee.escapeVector());
        assertEquals(Facing.NORTH.toAbsolute(ORIGIN, threat.relativeDirection()), flee.hazardPos());

        BodySnapshot withShield = with(
            20.0, 20, 300, false, false, false, false, true, 0.0, 0, List.of()
        );
        ReflexDecision.Override shield = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(withShield, List.of(threat))
        );
        assertEquals(ReflexAction.DODGE_AND_SHIELD, shield.action());
        assertEquals(ReflexReason.CREEPER_PROXIMITY, shield.reason());
        assertEquals(new RelativeVec3(-3, 1, 0), shield.escapeVector());

        AudioThreat farThreat = new AudioThreat("creeper.primed", new RelativeVec3(8, 0, 0), 6.1, 100L);
        assertInstanceOf(ReflexDecision.Allow.class, engine.evaluate(withoutShield, List.of(farThreat)));
    }

    @Test
    void picksClosestCreeperThreatWhenMultipleAreInRange() {
        AudioThreat farther = new AudioThreat("creeper.primed", new RelativeVec3(5, 0, 0), 5.0, 100L);
        AudioThreat closer = new AudioThreat("entity.creeper.primed", new RelativeVec3(0, 2, 0), 2.0, 100L);

        ReflexDecision.Override decision = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(safeSnapshot(), List.of(farther, closer))
        );
        assertEquals(ReflexReason.CREEPER_PROXIMITY, decision.reason());
        assertEquals(new RelativeVec3(0, -2, 0), decision.escapeVector());
    }

    @Test
    void dodgesOrFleesOnSuddenIncomingDamage() {
        BodySnapshot withoutShield = with(
            18.0, 20, 300, false, false, false, false, false, 2.0, 0, List.of()
        );
        ReflexDecision.Override flee = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(withoutShield, List.of())
        );
        assertEquals(ReflexAction.FLEE_AWAY, flee.action());
        assertEquals(ReflexReason.INCOMING_DAMAGE, flee.reason());
        assertTrue(flee.suggestedDetour());

        BodySnapshot withShield = with(
            18.0, 20, 300, false, false, false, false, true, 4.0, 0, List.of()
        );
        ReflexDecision.Override shield = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(withShield, List.of())
        );
        assertEquals(ReflexAction.DODGE_AND_SHIELD, shield.action());
        assertEquals(ReflexReason.INCOMING_DAMAGE, shield.reason());
    }

    @Test
    void eatsWhenFoodOrHealthLowAndFoodAvailable() {
        BodySnapshot lowFood = with(
            20.0, 14, 300, false, false, false, true, false, 0.0, 0, List.of()
        );
        ReflexDecision.Override eatFood = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(lowFood, List.of())
        );
        assertEquals(ReflexAction.EAT_FOOD, eatFood.action());
        assertEquals(ReflexReason.LOW_FOOD, eatFood.reason());
        assertFalse(eatFood.suggestedDetour());

        BodySnapshot lowHealth = with(
            14.0, 20, 300, false, false, false, true, false, 0.0, 0, List.of()
        );
        ReflexDecision.Override eatHealth = assertInstanceOf(
            ReflexDecision.Override.class,
            engine.evaluate(lowHealth, List.of())
        );
        assertEquals(ReflexAction.EAT_FOOD, eatHealth.action());
        assertEquals(ReflexReason.LOW_HEALTH_EAT, eatHealth.reason());

        BodySnapshot noFoodItem = with(
            10.0, 8, 300, false, false, false, false, false, 0.0, 0, List.of()
        );
        assertInstanceOf(ReflexDecision.Allow.class, engine.evaluate(noFoodItem, List.of()));
    }

    @Test
    void enforcesStrictPriorityOrder() {
        AudioThreat creeper = new AudioThreat("creeper.primed", new RelativeVec3(2, 0, 0), 2.0, 100L);
        BodySnapshot allDanger = with(
            6.0, 4, 20, true, false, false, true, false, 6.0, 10,
            List.of(new HazardProbe(STEP_NORTH, HazardKind.LAVA))
        );
        assertEquals(
            ReflexReason.LAVA_OBSTRUCTION,
            assertInstanceOf(ReflexDecision.Override.class, engine.evaluate(allDanger, List.of(creeper))).reason()
        );

        BodySnapshot noLava = with(
            6.0, 4, 20, true, false, false, true, false, 6.0, 10, List.of()
        );
        assertEquals(
            ReflexReason.LETHAL_DROP,
            assertInstanceOf(ReflexDecision.Override.class, engine.evaluate(noLava, List.of(creeper))).reason()
        );

        BodySnapshot noDrop = with(
            6.0, 4, 20, true, false, false, true, false, 6.0, 0, List.of()
        );
        assertEquals(
            ReflexReason.DROWNING,
            assertInstanceOf(ReflexDecision.Override.class, engine.evaluate(noDrop, List.of(creeper))).reason()
        );

        BodySnapshot dry = with(
            6.0, 4, 300, false, false, false, true, false, 6.0, 0, List.of()
        );
        assertEquals(
            ReflexReason.CREEPER_PROXIMITY,
            assertInstanceOf(ReflexDecision.Override.class, engine.evaluate(dry, List.of(creeper))).reason()
        );

        assertEquals(
            ReflexReason.INCOMING_DAMAGE,
            assertInstanceOf(ReflexDecision.Override.class, engine.evaluate(dry, List.of())).reason()
        );

        BodySnapshot noDamage = with(
            6.0, 4, 300, false, false, false, true, false, 0.0, 0, List.of()
        );
        assertEquals(
            ReflexReason.LOW_FOOD,
            assertInstanceOf(ReflexDecision.Override.class, engine.evaluate(noDamage, List.of())).reason()
        );
    }
}
