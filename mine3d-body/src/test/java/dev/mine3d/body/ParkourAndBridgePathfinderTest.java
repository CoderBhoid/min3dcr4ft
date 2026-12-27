package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParkourAndBridgePathfinderTest {
    private final NativeAStarPathfinder pathfinder = new NativeAStarPathfinder();

    private static WalkabilityGrid gridFrom(Map<BlockPos3i, CellCondition> cells) {
        return pos -> cells.getOrDefault(pos, CellCondition.AIR);
    }

    private static PathingConstraints parkourAndBridge(int foodLevel, int blocks, int reserve, BridgeMode mode) {
        return new PathingConstraints(3, 4096, false, true, true, true, foodLevel, blocks, reserve, mode);
    }

    private static void putGapFloor(Map<BlockPos3i, CellCondition> cells, int xStart, int xEnd, int floorY) {
        for (int x = xStart; x <= xEnd; x++) {
            cells.put(new BlockPos3i(x, floorY, 0), CellCondition.SOLID);
        }
    }

    @Test
    void validatesNewConstraintFieldsAndConvertsNoneBridgeModeToNinja() {
        PathingConstraints converted = new PathingConstraints(
            3, 1024, false, true, true, true, 12, 8, 2, BridgeMode.NONE
        );
        assertEquals(BridgeMode.NINJA, converted.preferredBridgeMode());

        assertThrows(IllegalArgumentException.class, () ->
            new PathingConstraints(3, 1024, false, true, true, true, -1, 8, 2, BridgeMode.NINJA));
        assertThrows(IllegalArgumentException.class, () ->
            new PathingConstraints(3, 1024, false, true, true, true, 12, -1, 2, BridgeMode.NINJA));
        assertThrows(IllegalArgumentException.class, () ->
            new PathingConstraints(3, 1024, false, true, true, true, 12, 8, -1, BridgeMode.NINJA));
        assertThrows(NullPointerException.class, () ->
            new PathingConstraints(3, 1024, false, true, true, true, 12, 8, 2, null));
    }

    @Test
    void allowsCornerSafeDiagonalWalkOnOpenFloorAndBlocksCornerCutting() {
        Map<BlockPos3i, CellCondition> open = new HashMap<>();
        open.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        open.put(new BlockPos3i(1, -1, 0), CellCondition.SOLID);
        open.put(new BlockPos3i(0, -1, 1), CellCondition.SOLID);
        open.put(new BlockPos3i(1, -1, 1), CellCondition.SOLID);

        PathingConstraints parkour = new PathingConstraints(3, 4096, false, true, true, false, 20, 0, 2, BridgeMode.NINJA);
        PathResult.Found foundOpen = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(gridFrom(open), new BlockPos3i(0, 0, 0), new BlockPos3i(1, 0, 1), parkour)
        );
        assertEquals(List.of(new BlockPos3i(0, 0, 0), new BlockPos3i(1, 0, 1)), foundOpen.path());
        assertEquals(MoveType.DIAGONAL_WALK, foundOpen.steps().get(1).moveType());
        assertEquals(Math.sqrt(2.0), foundOpen.totalCost(), 1e-6);

        Map<BlockPos3i, CellCondition> blockedCorner = new HashMap<>(open);
        blockedCorner.put(new BlockPos3i(1, 0, 0), CellCondition.SOLID);
        PathResult.Found detour = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(gridFrom(blockedCorner), new BlockPos3i(0, 0, 0), new BlockPos3i(1, 0, 1), parkour)
        );
        assertEquals(
            List.of(new BlockPos3i(0, 0, 0), new BlockPos3i(0, 0, 1), new BlockPos3i(1, 0, 1)),
            detour.path()
        );
        assertFalse(detour.steps().stream().anyMatch(s -> s.moveType() == MoveType.DIAGONAL_WALK));

        Map<BlockPos3i, CellCondition> blockedOtherCorner = new HashMap<>(open);
        blockedOtherCorner.put(new BlockPos3i(0, 1, 1), CellCondition.SOLID);
        PathResult.Found detourOther = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(gridFrom(blockedOtherCorner), new BlockPos3i(0, 0, 0), new BlockPos3i(1, 0, 1), parkour)
        );
        assertEquals(
            List.of(new BlockPos3i(0, 0, 0), new BlockPos3i(1, 0, 0), new BlockPos3i(1, 0, 1)),
            detourOther.path()
        );
        assertFalse(detourOther.steps().stream().anyMatch(s -> s.moveType() == MoveType.DIAGONAL_WALK));
    }

    @Test
    void oneBlockGapPrefersJumpGapOverBridgingForAllAllowedElevations() {
        int[] landingYs = {0, 1, -1, -2};
        PathingConstraints constraints = parkourAndBridge(20, 32, 2, BridgeMode.NINJA);

        for (int dy : landingYs) {
            Map<BlockPos3i, CellCondition> cells = new HashMap<>();
            cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
            // Non-lethal pit under gap; for dy=-2 use water so drop+step-up (3.25) doesn't bypass jumping (3.7).
            cells.put(new BlockPos3i(1, -4, 0), dy == -2 ? CellCondition.WATER : CellCondition.SOLID);
            cells.put(new BlockPos3i(2, dy - 1, 0), CellCondition.SOLID);

            PathResult.Found found = assertInstanceOf(
                PathResult.Found.class,
                pathfinder.findPath(gridFrom(cells), new BlockPos3i(0, 0, 0), new BlockPos3i(2, dy, 0), constraints),
                "Expected path for dy=" + dy
            );
            assertEquals(List.of(new BlockPos3i(0, 0, 0), new BlockPos3i(2, dy, 0)), found.path(), "dy=" + dy);
            assertEquals(MoveType.JUMP_GAP, found.steps().get(1).moveType(), "dy=" + dy);
            assertEquals(0L, found.steps().stream().filter(s -> s.moveType() == MoveType.BRIDGE_STEP).count(), "dy=" + dy);
        }
    }

    @Test
    void twoBlockGapJumpsWithFoodAboveSixAndFallsBackWhenHungry() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        putGapFloor(cells, 1, 2, -4);
        cells.put(new BlockPos3i(3, -1, 0), CellCondition.SOLID);
        WalkabilityGrid grid = gridFrom(cells);

        PathResult.Found jumped = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(grid, new BlockPos3i(0, 0, 0), new BlockPos3i(3, 0, 0), parkourAndBridge(7, 32, 2, BridgeMode.NINJA))
        );
        assertEquals(MoveType.JUMP_GAP, jumped.steps().get(1).moveType());
        assertTrue(jumped.steps().get(1).sprint());

        PathResult.Found bridged = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(grid, new BlockPos3i(0, 0, 0), new BlockPos3i(3, 0, 0), parkourAndBridge(6, 32, 2, BridgeMode.NINJA))
        );
        assertFalse(bridged.steps().stream().anyMatch(s -> s.moveType() == MoveType.JUMP_GAP));
        assertEquals(2L, bridged.steps().stream().filter(s -> s.moveType() == MoveType.BRIDGE_STEP).count());

        PathingConstraints noBridge = new PathingConstraints(3, 4096, false, true, true, false, 6, 0, 2, BridgeMode.NINJA);
        assertInstanceOf(
            PathResult.Unreachable.class,
            pathfinder.findPath(grid, new BlockPos3i(0, 0, 0), new BlockPos3i(3, 0, 0), noBridge)
        );
    }

    @Test
    void threeBlockGapRequiresTwoBlockStraightRunwayAndFoodAboveSix() {
        Map<BlockPos3i, CellCondition> withRunway = new HashMap<>();
        withRunway.put(new BlockPos3i(-2, -1, 0), CellCondition.SOLID);
        withRunway.put(new BlockPos3i(-1, -1, 0), CellCondition.SOLID);
        withRunway.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        putGapFloor(withRunway, 1, 3, -4);
        withRunway.put(new BlockPos3i(4, -1, 0), CellCondition.SOLID);

        PathingConstraints parkourOnly = new PathingConstraints(3, 4096, false, true, true, false, 20, 0, 2, BridgeMode.NINJA);
        PathResult.Found jumped = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(gridFrom(withRunway), new BlockPos3i(0, 0, 0), new BlockPos3i(4, 0, 0), parkourOnly)
        );
        assertEquals(List.of(new BlockPos3i(0, 0, 0), new BlockPos3i(4, 0, 0)), jumped.path());
        assertEquals(MoveType.JUMP_GAP, jumped.steps().get(1).moveType());
        assertTrue(jumped.steps().get(1).sprint());

        // Block runway head clearance -> cannot 3-block jump
        Map<BlockPos3i, CellCondition> blockedRunway = new HashMap<>(withRunway);
        blockedRunway.put(new BlockPos3i(-2, 1, 0), CellCondition.SOLID);
        assertInstanceOf(
            PathResult.Unreachable.class,
            pathfinder.findPath(gridFrom(blockedRunway), new BlockPos3i(0, 0, 0), new BlockPos3i(4, 0, 0), parkourOnly)
        );

        // Hungry -> cannot 3-block jump
        PathingConstraints hungry = new PathingConstraints(3, 4096, false, true, true, false, 6, 0, 2, BridgeMode.NINJA);
        assertInstanceOf(
            PathResult.Unreachable.class,
            pathfinder.findPath(gridFrom(withRunway), new BlockPos3i(0, 0, 0), new BlockPos3i(4, 0, 0), hungry)
        );
    }

    @Test
    void ceilingAtYPlusTwoRejectsJumpGap() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, -4, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(2, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, 2, 0), CellCondition.SOLID);

        PathingConstraints parkourOnly = new PathingConstraints(3, 4096, false, true, true, false, 20, 0, 2, BridgeMode.NINJA);
        assertInstanceOf(
            PathResult.Unreachable.class,
            pathfinder.findPath(gridFrom(cells), new BlockPos3i(0, 0, 0), new BlockPos3i(2, 0, 0), parkourOnly)
        );

        Map<BlockPos3i, CellCondition> takeoffBonk = new HashMap<>(cells);
        takeoffBonk.remove(new BlockPos3i(1, 2, 0));
        takeoffBonk.put(new BlockPos3i(0, 2, 0), CellCondition.SOLID);
        assertInstanceOf(
            PathResult.Unreachable.class,
            pathfinder.findPath(gridFrom(takeoffBonk), new BlockPos3i(0, 0, 0), new BlockPos3i(2, 0, 0), parkourOnly)
        );
    }

    @Test
    void hazardPitBelowGapRejectsJumpAndAutoDowngradesBridgeToSafeSneak() {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        cells.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        cells.put(new BlockPos3i(1, -2, 0), CellCondition.HAZARD_LAVA);
        cells.put(new BlockPos3i(2, -1, 0), CellCondition.SOLID);

        PathResult.Found found = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(gridFrom(cells), new BlockPos3i(0, 0, 0), new BlockPos3i(2, 0, 0), parkourAndBridge(20, 10, 2, BridgeMode.NINJA))
        );
        assertEquals(3, found.path().size());
        PathStep bridgeStep = found.steps().get(1);
        assertEquals(MoveType.BRIDGE_STEP, bridgeStep.moveType());
        assertEquals(BridgeMode.SAFE_SNEAK, bridgeStep.bridgeMode());
        assertEquals(new BlockPos3i(0, -1, 0), bridgeStep.supportPos());
    }

    @Test
    void fiveBlockGapUsesNinjaOverSafeFloorAndSafeSneakOverVoid() {
        Map<BlockPos3i, CellCondition> safePit = new HashMap<>();
        safePit.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        putGapFloor(safePit, 1, 5, -3);
        safePit.put(new BlockPos3i(6, -1, 0), CellCondition.SOLID);

        PathResult.Found ninja = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(gridFrom(safePit), new BlockPos3i(0, 0, 0), new BlockPos3i(6, 0, 0), parkourAndBridge(20, 10, 2, BridgeMode.NINJA))
        );
        List<PathStep> ninjaBridges = ninja.steps().stream().filter(s -> s.moveType() == MoveType.BRIDGE_STEP).toList();
        assertEquals(5, ninjaBridges.size());
        assertTrue(ninjaBridges.stream().allMatch(s -> s.bridgeMode() == BridgeMode.NINJA));

        Map<BlockPos3i, CellCondition> voidPit = new HashMap<>();
        voidPit.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        voidPit.put(new BlockPos3i(6, -1, 0), CellCondition.SOLID);

        PathResult.Found safeSneak = assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(gridFrom(voidPit), new BlockPos3i(0, 0, 0), new BlockPos3i(6, 0, 0), parkourAndBridge(20, 10, 2, BridgeMode.NINJA))
        );
        List<PathStep> safeBridges = safeSneak.steps().stream().filter(s -> s.moveType() == MoveType.BRIDGE_STEP).toList();
        assertEquals(5, safeBridges.size());
        assertTrue(safeBridges.stream().allMatch(s -> s.bridgeMode() == BridgeMode.SAFE_SNEAK));
    }

    @Test
    void rejectsBridgingWhenExpendableBlocksCannotPreserveReserve() {
        Map<BlockPos3i, CellCondition> voidPit = new HashMap<>();
        voidPit.put(new BlockPos3i(0, -1, 0), CellCondition.SOLID);
        voidPit.put(new BlockPos3i(6, -1, 0), CellCondition.SOLID);

        // Needs 5 blocks + reserve 2 = 7 total; 6 is insufficient
        assertInstanceOf(
            PathResult.Unreachable.class,
            pathfinder.findPath(gridFrom(voidPit), new BlockPos3i(0, 0, 0), new BlockPos3i(6, 0, 0), parkourAndBridge(20, 6, 2, BridgeMode.NINJA))
        );

        // Exactly 7 succeeds
        assertInstanceOf(
            PathResult.Found.class,
            pathfinder.findPath(gridFrom(voidPit), new BlockPos3i(0, 0, 0), new BlockPos3i(6, 0, 0), parkourAndBridge(20, 7, 2, BridgeMode.NINJA))
        );
    }
}
