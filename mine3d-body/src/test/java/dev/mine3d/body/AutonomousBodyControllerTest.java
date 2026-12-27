package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.Facing;
import dev.mine3d.spatial.HazardKind;
import dev.mine3d.spatial.RelativeVec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutonomousBodyControllerTest {
    private static final DimensionId OVERWORLD = new DimensionId("minecraft:overworld");

    private static WalkabilityGrid flatFloor(int minX, int maxX, int minZ, int maxZ, int floorY) {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                cells.put(new BlockPos3i(x, floorY, z), CellCondition.SOLID);
            }
        }
        return pos -> cells.getOrDefault(pos, CellCondition.AIR);
    }

    private static BodySnapshot snapshot(
        BlockPos3i pos,
        long tick,
        int foodLevel,
        double health,
        int airTicks,
        boolean underwater,
        boolean hasFoodItem,
        boolean hasShield,
        BlockPos3i proposedStep,
        int dropDepth,
        List<HazardProbe> hazards
    ) {
        return new BodySnapshot(
            pos,
            Facing.EAST,
            health,
            20.0,
            foodLevel,
            airTicks,
            300,
            underwater,
            false,
            false,
            hasFoodItem,
            hasShield,
            0.0,
            proposedStep,
            dropDepth,
            hazards,
            tick
        );
    }

    private static BodySnapshot safeSnapshot(BlockPos3i pos, long tick) {
        return snapshot(pos, tick, 20, 20.0, 300, false, false, false, pos.add(1, 0, 0), 0, List.of());
    }

    private static BodyTickContext contextAt(BlockPos3i pos) {
        return new BodyTickContext(
            pos.x() + 0.5,
            pos.y(),
            pos.z() + 0.5,
            0.0f,
            0.0f,
            true,
            false,
            null,
            Map.of(),
            Map.of(),
            List.of(),
            30.0
        );
    }

    @Test
    void safetyReflexesOverrideTravelToAndResumeOnceCleared() {
        WalkabilityGrid grid = flatFloor(-2, 8, -3, 3, -1);
        AutonomousBodyController controller = new AutonomousBodyController();
        controller.setGoal(new Goal.TravelTo(OVERWORLD, new BlockPos3i(5, 0, 0), 0.5), 0L);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        BlockPos3i hazard = new BlockPos3i(1, 0, 0);

        BodyTickResult lava1 = controller.tick(
            snapshot(start, 1L, 20, 20.0, 300, false, false, false, hazard, 0,
                List.of(new HazardProbe(hazard, HazardKind.LAVA))),
            List.of(),
            grid,
            contextAt(start)
        );
        assertEquals(BodyState.REFLEX_OVERRIDE, lava1.status().state());
        assertEquals("LAVA_OBSTRUCTION", lava1.status().activeReflex());
        assertFalse(lava1.intent().forward());
        assertEquals(1, lava1.interrupts().size());
        assertEquals("LAVA_OBSTRUCTION", lava1.interrupts().getFirst().reason());

        BodyTickResult lava2 = controller.tick(
            snapshot(start, 2L, 20, 20.0, 300, false, false, false, hazard, 0,
                List.of(new HazardProbe(hazard, HazardKind.LAVA))),
            List.of(),
            grid,
            contextAt(start)
        );
        assertTrue(lava2.interrupts().isEmpty());

        BodyTickResult drop = controller.tick(
            snapshot(start, 3L, 20, 20.0, 300, false, false, false, new BlockPos3i(1, 0, 0), 5, List.of()),
            List.of(),
            grid,
            contextAt(start)
        );
        assertEquals("LETHAL_DROP", drop.status().activeReflex());
        assertTrue(drop.intent().sneak());
        assertFalse(drop.intent().forward());

        BodyTickResult drown = controller.tick(
            snapshot(start, 4L, 20, 20.0, 40, true, false, false, start.add(1, 0, 0), 0, List.of()),
            List.of(),
            grid,
            contextAt(start)
        );
        assertEquals("DROWNING", drown.status().activeReflex());
        assertTrue(drown.intent().jump());
        assertFalse(drown.intent().forward());

        AudioThreat creeperFront = new AudioThreat(
            "minecraft:entity.creeper.primed",
            new RelativeVec3(2, -1, 0),
            2.2,
            5L
        );
        BodyTickResult flee = controller.tick(
            safeSnapshot(start, 5L),
            List.of(creeperFront),
            grid,
            contextAt(start)
        );
        assertEquals("CREEPER_PROXIMITY", flee.status().activeReflex());
        assertTrue(flee.intent().backward());
        assertTrue(flee.intent().right());
        assertTrue(flee.intent().sprint());
        assertFalse(flee.intent().useItem());

        BodyTickResult shield = controller.tick(
            snapshot(start, 6L, 20, 20.0, 300, false, false, true, start.add(1, 0, 0), 0, List.of()),
            List.of(creeperFront),
            grid,
            contextAt(start)
        );
        assertEquals("CREEPER_PROXIMITY", shield.status().activeReflex());
        assertTrue(shield.intent().useItem());
        assertTrue(shield.intent().backward());

        BodyTickContext eatCtx = new BodyTickContext(
            0.5, 0.0, 0.5, 0.0f, 0.0f, true, false, 3,
            Map.of(), Map.of(), List.of(), 30.0
        );
        BodyTickResult eat = controller.tick(
            snapshot(start, 7L, 10, 20.0, 300, false, true, false, start.add(1, 0, 0), 0, List.of()),
            List.of(),
            grid,
            eatCtx
        );
        assertEquals("LOW_FOOD", eat.status().activeReflex());
        assertTrue(eat.intent().useItem());
        assertEquals(3, eat.intent().selectHotbarSlot());
        assertFalse(eat.intent().forward());

        BodyTickResult resumed = controller.tick(safeSnapshot(start, 8L), List.of(), grid, contextAt(start));
        assertEquals(BodyState.ACTIVE, resumed.status().state());
        assertNull(resumed.status().activeReflex());
        assertTrue(resumed.intent().forward());
        assertNotEquals(hazard, resumed.status().currentWaypoint());
    }

    @Test
    void travelToFollowsWaypointsClimbsAndCompletesIdle() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, 0, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(2, 0, 0), CellCondition.SOLID);
        WalkabilityGrid grid = pos -> cells.getOrDefault(pos, CellCondition.AIR);

        AutonomousBodyController controller = new AutonomousBodyController();
        controller.setGoal(new Goal.TravelTo(OVERWORLD, new BlockPos3i(2, 1, 0), 0.5), 10L);

        BlockPos3i p0 = new BlockPos3i(0, 0, 0);
        BodyTickResult step1 = controller.tick(safeSnapshot(p0, 11L), List.of(), grid, contextAt(p0));
        assertEquals(BodyState.ACTIVE, step1.status().state());
        assertTrue(step1.intent().forward());
        assertTrue(step1.intent().jump());
        assertEquals(-30.0f, step1.intent().targetYaw(), 1e-4f);
        assertEquals(new BlockPos3i(1, 1, 0), step1.status().currentWaypoint());

        BlockPos3i p1 = new BlockPos3i(1, 1, 0);
        BodyTickResult step2 = controller.tick(safeSnapshot(p1, 12L), List.of(), grid, contextAt(p1));
        assertEquals(BodyState.ACTIVE, step2.status().state());
        assertTrue(step2.intent().forward());
        assertFalse(step2.intent().jump());
        assertEquals(new BlockPos3i(2, 1, 0), step2.status().currentWaypoint());

        BlockPos3i p2 = new BlockPos3i(2, 1, 0);
        BodyTickResult done = controller.tick(safeSnapshot(p2, 13L), List.of(), grid, contextAt(p2));
        assertEquals(BodyState.COMPLETED, done.status().state());
        assertEquals(BodyIntent.IDLE, done.intent());
    }

    @Test
    void travelToUsesWaterFallbackWhenInWaterOrLandUnreachable() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, 0, 0), CellCondition.WATER);
        cells.put(new BlockPos3i(2, -1, 0), CellCondition.SOLID);
        WalkabilityGrid grid = pos -> cells.getOrDefault(pos, CellCondition.AIR);

        AutonomousBodyController controller = new AutonomousBodyController();
        controller.setGoal(new Goal.TravelTo(OVERWORLD, new BlockPos3i(2, 0, 0), 0.5), 0L);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        BodyTickResult fallback = controller.tick(safeSnapshot(start, 1L), List.of(), grid, contextAt(start));
        assertEquals(BodyState.ACTIVE, fallback.status().state());
        assertTrue(fallback.intent().forward());

        BodyTickContext inWaterCtx = new BodyTickContext(
            0.5, 0.0, 0.5, -90.0f, 0.0f, false, true, null,
            Map.of(), Map.of(), List.of(), 30.0
        );
        BodyTickResult swimming = controller.tick(safeSnapshot(start, 2L), List.of(), grid, inWaterCtx);
        assertEquals(BodyState.ACTIVE, swimming.status().state());
        assertTrue(swimming.intent().jump());
        assertTrue(swimming.intent().forward());
    }

    @Test
    void stuckWatchdogNudgesReplansAndInterruptsWhenExhausted() {
        WalkabilityGrid grid = flatFloor(-4, 6, -4, 4, -1);
        StuckWatchdog watchdog = new StuckWatchdog(1, 2, 2, 0.35);
        AutonomousBodyController controller = new AutonomousBodyController(
            new SafetyReflexEngine(SafetyReflexConfig.defaults()),
            new NativeAStarPathfinder(),
            PathingConstraints.defaults(),
            watchdog
        );
        controller.setGoal(new Goal.TravelTo(OVERWORLD, new BlockPos3i(5, 0, 0), 0.5), 0L);
        BlockPos3i start = new BlockPos3i(0, 0, 0);

        BodyTickResult r0 = controller.tick(safeSnapshot(start, 1L), List.of(), grid, contextAt(start));
        BlockPos3i initialWp = r0.status().currentWaypoint();
        assertNotNull(initialWp);
        assertFalse(r0.intent().jump());

        BodyTickResult nudge1 = controller.tick(safeSnapshot(start, 2L), List.of(), grid, contextAt(start));
        assertTrue(nudge1.intent().jump());
        assertTrue(nudge1.intent().left() || nudge1.intent().right());

        BodyTickResult replan1 = controller.tick(safeSnapshot(start, 3L), List.of(), grid, contextAt(start));
        assertEquals(1, replan1.status().stuckRetries());
        assertNotEquals(initialWp, replan1.status().currentWaypoint());

        BodyTickResult nudge2 = controller.tick(safeSnapshot(start, 4L), List.of(), grid, contextAt(start));
        assertTrue(nudge2.intent().jump());
        assertTrue(nudge2.intent().left() != nudge1.intent().left() || nudge2.intent().right() != nudge1.intent().right());

        controller.tick(safeSnapshot(start, 5L), List.of(), grid, contextAt(start));
        assertEquals(2, controller.status().stuckRetries());

        controller.tick(safeSnapshot(start, 6L), List.of(), grid, contextAt(start));
        BodyTickResult exhausted = controller.tick(safeSnapshot(start, 7L), List.of(), grid, contextAt(start));
        assertEquals(BodyState.INTERRUPTED, exhausted.status().state());
        assertEquals(BodyIntent.IDLE, exhausted.intent());
        assertEquals("STUCK_EXHAUSTED", exhausted.status().lastInterruptReason());
        assertEquals("STUCK_EXHAUSTED", exhausted.interrupts().getFirst().reason());
    }

    @Test
    void gatherMaterialsProgressesLocateNavigateMineCollectCompleted() {
        WalkabilityGrid grid = flatFloor(-2, 10, -3, 3, -1);
        AutonomousBodyController controller = new AutonomousBodyController();
        controller.setGoal(new Goal.GatherMaterials(Map.of("minecraft:oak_log", 1)), 0L);

        BlockPos3i logPos = new BlockPos3i(6, 0, 0);
        BlockPos3i start = new BlockPos3i(0, 0, 0);

        BodyTickContext navCtx = new BodyTickContext(
            0.5, 0.0, 0.5, -90.0f, 0.0f, true, false, null,
            Map.of(), Map.of("minecraft:oak_log", 0), List.of(logPos), 90.0
        );
        BodyTickResult nav = controller.tick(safeSnapshot(start, 1L), List.of(), grid, navCtx);
        assertEquals(BodyState.ACTIVE, nav.status().state());
        assertTrue(nav.intent().forward());
        assertNull(nav.intent().breakBlockPos());

        BlockPos3i inReach = new BlockPos3i(3, 0, 0);
        BodyTickContext mineAimCtx = new BodyTickContext(
            3.5, 0.0, 0.5, -90.0f, 0.0f, true, false, null,
            Map.of(), Map.of("minecraft:oak_log", 0), List.of(logPos), 90.0
        );
        BodyTickResult mineAim = controller.tick(safeSnapshot(inReach, 2L), List.of(), grid, mineAimCtx);
        assertEquals(BodyState.ACTIVE, mineAim.status().state());
        assertNull(mineAim.intent().breakBlockPos());
        assertFalse(mineAim.intent().forward());

        BodyTickContext mineAlignedCtx = new BodyTickContext(
            3.5, 0.0, 0.5, mineAim.intent().targetYaw(), mineAim.intent().targetPitch(), true, false, null,
            Map.of(), Map.of("minecraft:oak_log", 0), List.of(logPos), 90.0
        );
        BodyTickResult mineSettle = controller.tick(safeSnapshot(inReach, 3L), List.of(), grid, mineAlignedCtx);
        assertEquals(BodyState.ACTIVE, mineSettle.status().state());
        assertNull(mineSettle.intent().breakBlockPos());
        assertFalse(mineSettle.intent().forward());

        BodyTickResult mineAct = controller.tick(safeSnapshot(inReach, 4L), List.of(), grid, mineAlignedCtx);
        assertEquals(BodyState.ACTIVE, mineAct.status().state());
        assertEquals(logPos, mineAct.intent().breakBlockPos());
        assertFalse(mineAct.intent().forward());

        BodyTickResult mineLocked = controller.tick(safeSnapshot(inReach, 5L), List.of(), grid, mineAlignedCtx);
        assertEquals(BodyState.ACTIVE, mineLocked.status().state());
        assertEquals(logPos, mineLocked.intent().breakBlockPos());
        assertFalse(mineLocked.intent().forward());

        BodyTickContext collectCtx = new BodyTickContext(
            3.5, 0.0, 0.5, mineAlignedCtx.currentYaw(), mineAlignedCtx.currentPitch(), true, false, null,
            Map.of(), Map.of("minecraft:oak_log", 0), List.of(), 90.0
        );
        BodyTickResult collect = controller.tick(safeSnapshot(inReach, 6L), List.of(), grid, collectCtx);
        assertEquals(BodyState.ACTIVE, collect.status().state());
        assertNull(collect.intent().breakBlockPos());
        assertTrue(collect.intent().forward());

        BodyTickContext doneCtx = new BodyTickContext(
            5.5, 0.0, 0.5, mineAlignedCtx.currentYaw(), mineAlignedCtx.currentPitch(), true, false, null,
            Map.of(), Map.of("minecraft:oak_log", 1), List.of(), 90.0
        );
        BodyTickResult completed = controller.tick(safeSnapshot(new BlockPos3i(5, 0, 0), 7L), List.of(), grid, doneCtx);
        assertEquals(BodyState.COMPLETED, completed.status().state());
        assertEquals(BodyIntent.IDLE, completed.intent());
    }

    @Test
    void gatherMaterialsMineReaimsAfterReflexAndForNextBlock() {
        WalkabilityGrid grid = flatFloor(-2, 10, -3, 3, -1);
        AutonomousBodyController controller = new AutonomousBodyController(
            new SafetyReflexEngine(SafetyReflexConfig.defaults()),
            new NativeAStarPathfinder(),
            PathingConstraints.defaults(),
            StuckWatchdog.defaults(),
            new AimConfig(true, 4.0f, 2, 2, 15.0f)
        );
        controller.setGoal(new Goal.GatherMaterials(Map.of("minecraft:oak_log", 2)), 0L);

        BlockPos3i firstLog = new BlockPos3i(5, 0, 0);
        BlockPos3i secondLog = new BlockPos3i(5, 0, 1);
        BlockPos3i stand = new BlockPos3i(3, 0, 0);

        float yaw = -90.0f;
        float pitch = 0.0f;
        List<BlockPos3i> both = List.of(firstLog, secondLog);

        BodyTickResult aim1 = controller.tick(
            safeSnapshot(stand, 1L), List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 0), both, 15.0)
        );
        assertNull(aim1.intent().breakBlockPos());
        yaw = aim1.intent().targetYaw();
        pitch = aim1.intent().targetPitch();

        BodyTickResult settle1 = controller.tick(
            safeSnapshot(stand, 2L), List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 0), both, 15.0)
        );
        assertNull(settle1.intent().breakBlockPos());

        BodyTickResult settle2 = controller.tick(
            safeSnapshot(stand, 3L), List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 0), both, 15.0)
        );
        assertNull(settle2.intent().breakBlockPos());

        BodyTickResult act = controller.tick(
            safeSnapshot(stand, 4L), List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 0), both, 15.0)
        );
        assertEquals(firstLog, act.intent().breakBlockPos());

        BlockPos3i hazard = new BlockPos3i(4, 0, 0);
        BodyTickResult reflex = controller.tick(
            snapshot(stand, 5L, 20, 20.0, 300, false, false, false, hazard, 0,
                List.of(new HazardProbe(hazard, HazardKind.LAVA))),
            List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 0), both, 15.0)
        );
        assertEquals(BodyState.REFLEX_OVERRIDE, reflex.status().state());
        assertNull(reflex.intent().breakBlockPos());

        BodyTickResult resetSettle1 = controller.tick(
            safeSnapshot(stand, 6L), List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 0), both, 15.0)
        );
        assertNull(resetSettle1.intent().breakBlockPos());

        BodyTickResult resetSettle2 = controller.tick(
            safeSnapshot(stand, 7L), List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 0), both, 15.0)
        );
        assertNull(resetSettle2.intent().breakBlockPos());

        BodyTickResult resumeAct = controller.tick(
            safeSnapshot(stand, 8L), List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 0), both, 15.0)
        );
        assertEquals(firstLog, resumeAct.intent().breakBlockPos());

        BodyTickResult collect = controller.tick(
            safeSnapshot(stand, 9L), List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 0), List.of(secondLog), 15.0)
        );
        assertNull(collect.intent().breakBlockPos());

        BodyTickResult nextAim = controller.tick(
            safeSnapshot(stand, 10L), List.of(), grid,
            new BodyTickContext(3.5, 0.0, 0.5, yaw, pitch, true, false, null,
                Map.of(), Map.of("minecraft:oak_log", 1), List.of(secondLog), 15.0)
        );
        assertNull(nextAim.intent().breakBlockPos());
    }

    @Test
    void gatherMaterialsInterruptsWhenTargetNotFound() {
        WalkabilityGrid grid = flatFloor(-2, 4, -2, 2, -1);
        AutonomousBodyController controller = new AutonomousBodyController();
        controller.setGoal(new Goal.GatherMaterials(Map.of("minecraft:iron_ore", 1)), 0L);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        BodyTickResult result = controller.tick(safeSnapshot(start, 1L), List.of(), grid, contextAt(start));
        assertEquals(BodyState.INTERRUPTED, result.status().state());
        assertEquals(BodyIntent.IDLE, result.intent());
        assertEquals("TARGET_NOT_FOUND", result.status().lastInterruptReason());
    }

    @Test
    void exploreRadiusAdvancesAcrossFrontierLegs() {
        WalkabilityGrid grid = flatFloor(-12, 12, -12, 12, -1);
        AutonomousBodyController controller = new AutonomousBodyController();
        BlockPos3i center = new BlockPos3i(0, 0, 0);
        controller.setGoal(new Goal.ExploreRadius(center, 8), 0L);

        Set<BlockPos3i> visitedTargets = new HashSet<>();
        List<BlockPos3i> legWaypoints = new ArrayList<>();
        BlockPos3i pos = center;
        for (int i = 0; i < 40 && visitedTargets.size() < 2; i++) {
            BodyTickResult res = controller.tick(safeSnapshot(pos, i + 1L), List.of(), grid, contextAt(pos));
            assertEquals(BodyState.ACTIVE, res.status().state());
            BlockPos3i wp = res.status().currentWaypoint();
            assertNotNull(wp);
            if (!legWaypoints.contains(wp)) {
                legWaypoints.add(wp);
            }
            if (Math.hypot(wp.x() - center.x(), wp.z() - center.z()) >= 4.0) {
                visitedTargets.add(wp);
            }
            pos = wp;
        }
        assertTrue(visitedTargets.size() >= 2, "Expected at least 2 frontier legs, visited=" + visitedTargets);
    }

    @Test
    void followEntityHandlesMissingWithinRangeAndChasing() {
        WalkabilityGrid grid = flatFloor(-2, 8, -2, 2, -1);
        AutonomousBodyController controller = new AutonomousBodyController();
        controller.setGoal(new Goal.FollowEntity("player-1", 2.0), 0L);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        BodyTickResult missing = controller.tick(safeSnapshot(start, 1L), List.of(), grid, contextAt(start));
        assertEquals(BodyIntent.IDLE, missing.intent());
        assertEquals("ENTITY_NOT_VISIBLE", missing.interrupts().getFirst().reason());

        BodyTickContext closeCtx = new BodyTickContext(
            0.5, 0.0, 0.5, 0.0f, 0.0f, true, false, null,
            Map.of("player-1", new BlockPos3i(2, 0, 0)), Map.of(), List.of(), 90.0
        );
        BodyTickResult holding = controller.tick(safeSnapshot(start, 2L), List.of(), grid, closeCtx);
        assertTrue(holding.intent().releaseAll());
        assertEquals(-90.0f, holding.intent().targetYaw(), 1e-4f);

        BodyTickContext farCtx = new BodyTickContext(
            0.5, 0.0, 0.5, 0.0f, 0.0f, true, false, null,
            Map.of("player-1", new BlockPos3i(5, 0, 0)), Map.of(), List.of(), 90.0
        );
        BodyTickResult chasing = controller.tick(safeSnapshot(start, 3L), List.of(), grid, farCtx);
        assertTrue(chasing.intent().forward());
        assertFalse(chasing.intent().releaseAll());
    }

    @Test
    void stopClearsGoalAndReturnsIdle() {
        WalkabilityGrid grid = flatFloor(-2, 6, -2, 2, -1);
        AutonomousBodyController controller = new AutonomousBodyController();
        controller.setGoal(new Goal.TravelTo(OVERWORLD, new BlockPos3i(5, 0, 0), 0.5), 0L);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        BodyTickResult active = controller.tick(safeSnapshot(start, 1L), List.of(), grid, contextAt(start));
        assertEquals(BodyState.ACTIVE, active.status().state());

        BodyIntent stopped = controller.stop();
        assertEquals(BodyIntent.IDLE, stopped);
        assertEquals(BodyState.IDLE, controller.status().state());
        assertNull(controller.status().currentWaypoint());
        assertEquals(0, controller.status().remainingWaypoints());

        BodyTickResult afterStop = controller.tick(safeSnapshot(start, 2L), List.of(), grid, contextAt(start));
        assertEquals(BodyState.IDLE, afterStop.status().state());
        assertEquals(BodyIntent.IDLE, afterStop.intent());
        assertNull(controller.currentStep());
        assertNull(controller.currentSteps());
    }

    @Test
    void travelToWithBridgeStepHoldsIdlePausesWatchdogAndAdvancesPastStep() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, -3, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(2, -3, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(3, -3, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(4, -3, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(5, -1, 0), CellCondition.SOLID);
        WalkabilityGrid grid = pos -> cells.getOrDefault(pos, CellCondition.AIR);

        PathingConstraints bridging = new PathingConstraints(3, 4096, false, true, true, true, 20, 10, 2, BridgeMode.NINJA);
        AutonomousBodyController controller = new AutonomousBodyController(
            new SafetyReflexEngine(SafetyReflexConfig.defaults()),
            new NativeAStarPathfinder(),
            bridging,
            new StuckWatchdog(1, 2, 1, 0.35)
        );
        controller.setGoal(new Goal.TravelTo(OVERWORLD, new BlockPos3i(5, 0, 0), 0.5), 0L);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        for (int t = 1; t <= 10; t++) {
            BodyTickResult res = controller.tick(safeSnapshot(start, t), List.of(), grid, contextAt(start));
            assertEquals(BodyState.ACTIVE, res.status().state());
            assertEquals(BodyIntent.IDLE, res.intent());
            assertEquals(0, res.status().stuckRetries());
            assertNotNull(controller.currentStep());
            assertEquals(MoveType.BRIDGE_STEP, controller.currentStep().moveType());
            assertNotNull(controller.currentSteps());
        }

        controller.advancePastCurrentStep();
        assertEquals(new BlockPos3i(2, 0, 0), controller.currentStep().pos());
        assertEquals(MoveType.BRIDGE_STEP, controller.currentStep().moveType());

        controller.replanCurrentGoal(grid, start);
        assertEquals(new BlockPos3i(1, 0, 0), controller.currentStep().pos());
    }

    @Test
    void travelToWithJumpGapSprintsTriggersJumpAtTakeoffAndWaitsForLanding() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, -4, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(2, -4, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(3, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(4, -1, 0), CellCondition.SOLID);
        WalkabilityGrid grid = pos -> cells.getOrDefault(pos, CellCondition.AIR);

        PathingConstraints parkour = new PathingConstraints(3, 4096, false, true, true, false, 20, 0, 2, BridgeMode.NINJA);
        AutonomousBodyController controller = new AutonomousBodyController(
            new SafetyReflexEngine(SafetyReflexConfig.defaults()),
            new NativeAStarPathfinder(),
            parkour,
            StuckWatchdog.defaults()
        );
        controller.setGoal(new Goal.TravelTo(OVERWORLD, new BlockPos3i(4, 0, 0), 0.5), 0L);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        // Facing South (0 deg) while target is East (-90 deg) -> turn in place crouched before running
        BodyTickResult turning = controller.tick(safeSnapshot(start, 1L), List.of(), grid, contextAt(start));
        assertEquals(MoveType.JUMP_GAP, controller.currentStep().moveType());
        assertFalse(turning.intent().forward());
        assertTrue(turning.intent().sneak());
        assertFalse(turning.intent().jump());

        // Facing East (-90 deg) at center of takeoff block (progress = 0.0 < 0.25 for 2-block gap) -> sprint forward, no jump yet
        BodyTickContext alignedCtx = new BodyTickContext(
            0.50, 0.0, 0.5, -90.0f, 0.0f, true, false, null, Map.of(), Map.of(), List.of(), 90.0
        );
        BodyTickResult approach = controller.tick(safeSnapshot(start, 2L), List.of(), grid, alignedCtx);
        assertEquals(MoveType.JUMP_GAP, controller.currentStep().moveType());
        assertTrue(approach.intent().forward());
        assertTrue(approach.intent().sprint());
        assertFalse(approach.intent().jump());

        // At takeoff threshold (posX = 0.80 -> progress = 0.30 >= 0.25, onGround = true) -> jump + sprint
        BodyTickContext takeoffCtx = new BodyTickContext(
            0.80, 0.0, 0.5, -90.0f, 0.0f, true, false, null, Map.of(), Map.of(), List.of(), 90.0
        );
        BodyTickResult takeoff = controller.tick(safeSnapshot(start, 3L), List.of(), grid, takeoffCtx);
        assertTrue(takeoff.intent().sprint());
        assertTrue(takeoff.intent().jump());

        // Airborne just over landing edge (horiz = 0.35 <= 0.45, onGround = false) -> must NOT advance waypoint
        BodyTickContext airborneCtx = new BodyTickContext(
            3.15, 0.2, 0.5, -90.0f, 0.0f, false, false, null, Map.of(), Map.of(), List.of(), 90.0
        );
        controller.tick(safeSnapshot(new BlockPos3i(2, 0, 0), 3L), List.of(), grid, airborneCtx);
        assertEquals(new BlockPos3i(3, 0, 0), controller.status().currentWaypoint());
        assertEquals(MoveType.JUMP_GAP, controller.currentStep().moveType());

        // Landed on edge (horiz = 0.35 <= 0.45, dy = 0.0, onGround = true) -> advances to (4,0,0)
        BodyTickContext landedCtx = new BodyTickContext(
            3.15, 0.0, 0.5, -90.0f, 0.0f, true, false, null, Map.of(), Map.of(), List.of(), 90.0
        );
        controller.tick(safeSnapshot(new BlockPos3i(2, 0, 0), 4L), List.of(), grid, landedCtx);
        assertEquals(new BlockPos3i(4, 0, 0), controller.status().currentWaypoint());
        assertEquals(MoveType.WALK, controller.currentStep().moveType());
    }

    @Test
    void tickWithConstraintsOverrideUsesLiveFoodAndBlocks() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, -4, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(2, -4, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(3, -1, 0), CellCondition.SOLID);
        WalkabilityGrid grid = pos -> cells.getOrDefault(pos, CellCondition.AIR);

        // Default constructor disables parkour & bridging
        AutonomousBodyController controller = new AutonomousBodyController();
        controller.setGoal(new Goal.TravelTo(OVERWORLD, new BlockPos3i(3, 0, 0), 0.5), 0L);

        BlockPos3i start = new BlockPos3i(0, 0, 0);
        PathingConstraints liveJump = new PathingConstraints(3, 4096, false, true, true, false, 20, 0, 2, BridgeMode.NINJA);
        BodyTickResult jumped = controller.tick(safeSnapshot(start, 1L), List.of(), grid, contextAt(start), liveJump);
        assertEquals(BodyState.ACTIVE, jumped.status().state());
        assertEquals(MoveType.JUMP_GAP, controller.currentStep().moveType());

        // New goal using default 4-arg tick still uses constructor constraints (no parkour/bridging)
        controller.setGoal(new Goal.TravelTo(OVERWORLD, new BlockPos3i(3, 0, 0), 0.5), 2L);
        BodyTickResult unreachable = controller.tick(safeSnapshot(start, 3L), List.of(), grid, contextAt(start));
        assertEquals(BodyState.INTERRUPTED, unreachable.status().state());
        assertEquals("PATH_UNREACHABLE", unreachable.status().lastInterruptReason());
    }
}
