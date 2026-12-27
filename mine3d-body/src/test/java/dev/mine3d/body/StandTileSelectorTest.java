package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StandTileSelectorTest {
    private static Map<BlockPos3i, CellCondition> flatFloor(int minX, int maxX, int minZ, int maxZ, int floorY) {
        Map<BlockPos3i, CellCondition> cells = new HashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                cells.put(new BlockPos3i(x, floorY, z), CellCondition.SOLID);
            }
        }
        return cells;
    }

    private static WalkabilityGrid gridFrom(Map<BlockPos3i, CellCondition> cells) {
        return pos -> cells.getOrDefault(pos, CellCondition.AIR);
    }

    @Test
    void rejectsOccludedCurrentAndCloserTilesInFavorOfClearLosTile() {
        Map<BlockPos3i, CellCondition> cells = flatFloor(1, 9, 1, 9, -1);
        WalkabilityGrid grid = gridFrom(cells);
        BlockPos3i target = new BlockPos3i(5, 0, 5);
        BlockPos3i playerPos = new BlockPos3i(5, 0, 4);
        AtomicInteger reachProbes = new AtomicInteger();

        BlockPos3i selected = StandTileSelector.select(
            grid,
            playerPos,
            target,
            Set.of(target),
            4.5,
            null,
            target.x() + 0.5,
            target.y() + 0.5,
            target.z() + 0.5,
            pos -> pos.z() >= 6,
            pos -> {
                reachProbes.incrementAndGet();
                return true;
            }
        );

        assertEquals(new BlockPos3i(5, 0, 6), selected);
        assertTrue(selected.z() >= 6);
        assertEquals(1, reachProbes.get());
    }

    @Test
    void doesNotConsumeProbeBudgetOnOccludedCandidates() {
        Map<BlockPos3i, CellCondition> cells = flatFloor(-4, 4, -4, 4, -1);
        WalkabilityGrid grid = gridFrom(cells);
        BlockPos3i target = new BlockPos3i(0, 0, 0);
        BlockPos3i playerPos = new BlockPos3i(0, 0, -1);
        BlockPos3i onlyClear = new BlockPos3i(0, 0, 3);
        AtomicInteger reachProbes = new AtomicInteger();

        BlockPos3i selected = StandTileSelector.select(
            grid,
            playerPos,
            target,
            Set.of(target),
            4.5,
            null,
            0.5,
            0.5,
            0.5,
            onlyClear::equals,
            pos -> {
                reachProbes.incrementAndGet();
                return pos.equals(onlyClear);
            },
            StandTileSelector.DEFAULT_FACING_YAW_TOLERANCE,
            1
        );

        assertEquals(onlyClear, selected);
        assertEquals(1, reachProbes.get());
    }

    @Test
    void prefersDirectionalAlignmentWithinToleranceAndSameY() {
        Map<BlockPos3i, CellCondition> coneCells = new HashMap<>();
        coneCells.put(new BlockPos3i(0, -1, 1), CellCondition.SOLID);
        coneCells.put(new BlockPos3i(1, -1, -2), CellCondition.SOLID);
        coneCells.put(new BlockPos3i(0, -1, -2), CellCondition.SOLID);
        WalkabilityGrid coneGrid = gridFrom(coneCells);
        BlockPos3i target = new BlockPos3i(0, 0, 0);

        BlockPos3i bestAligned = StandTileSelector.select(
            coneGrid,
            new BlockPos3i(2, 0, -2),
            target,
            Set.of(target),
            4.5,
            0.0f,
            0.5,
            0.5,
            0.5,
            pos -> true,
            pos -> true
        );
        assertEquals(new BlockPos3i(0, 0, -2), bestAligned);

        coneCells.remove(new BlockPos3i(0, -1, -2));
        BlockPos3i withinCone = StandTileSelector.select(
            gridFrom(coneCells),
            new BlockPos3i(0, 0, 1),
            target,
            Set.of(target),
            4.5,
            0.0f,
            0.5,
            0.5,
            0.5,
            pos -> true,
            pos -> true
        );
        assertEquals(new BlockPos3i(1, 0, -2), withinCone);

        Map<BlockPos3i, CellCondition> yCells = new HashMap<>();
        yCells.put(new BlockPos3i(0, 1, -1), CellCondition.SOLID);
        yCells.put(new BlockPos3i(0, -1, -3), CellCondition.SOLID);
        BlockPos3i sameY = StandTileSelector.select(
            gridFrom(yCells),
            new BlockPos3i(0, 0, 0),
            target,
            Set.of(target),
            4.5,
            0.0f,
            0.5,
            0.5,
            0.5,
            pos -> true,
            pos -> true
        );
        assertEquals(new BlockPos3i(0, 0, -3), sameY);
    }

    @Test
    void returnsNullWhenAllCandidatesOccludedOrUnreachable() {
        Map<BlockPos3i, CellCondition> cells = flatFloor(-3, 3, -3, 3, -1);
        WalkabilityGrid grid = gridFrom(cells);
        BlockPos3i target = new BlockPos3i(0, 0, 0);
        BlockPos3i playerPos = new BlockPos3i(0, 0, -1);

        assertNull(StandTileSelector.select(
            grid,
            playerPos,
            target,
            Set.of(target),
            4.5,
            null,
            0.5,
            0.5,
            0.5,
            pos -> false,
            pos -> true
        ));

        assertNull(StandTileSelector.select(
            grid,
            playerPos,
            target,
            Set.of(target, playerPos),
            4.5,
            null,
            0.5,
            0.5,
            0.5,
            pos -> true,
            pos -> false
        ));
    }

    @Test
    void validatesArguments() {
        WalkabilityGrid grid = pos -> CellCondition.AIR;
        BlockPos3i pos = new BlockPos3i(0, 0, 0);

        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), 0.0, null, 0.5, 0.5, 0.5, p -> true, p -> true));
        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), -2.0, null, 0.5, 0.5, 0.5, p -> true, p -> true));
        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), Double.NaN, null, 0.5, 0.5, 0.5, p -> true, p -> true));
        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), Double.POSITIVE_INFINITY, null, 0.5, 0.5, 0.5, p -> true, p -> true));

        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true, 30.0f, 0));
        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true, 30.0f, -1));

        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true, 0.0f, 1));
        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true, -5.0f, 1));
        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true, Float.NaN, 1));
        assertThrows(IllegalArgumentException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true, Float.POSITIVE_INFINITY, 1));

        assertThrows(NullPointerException.class, () ->
            StandTileSelector.select(null, pos, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true));
        assertThrows(NullPointerException.class, () ->
            StandTileSelector.select(grid, null, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true));
        assertThrows(NullPointerException.class, () ->
            StandTileSelector.select(grid, pos, null, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true));
        assertThrows(NullPointerException.class, () ->
            StandTileSelector.select(grid, pos, pos, null, 4.5, null, 0.5, 0.5, 0.5, p -> true, p -> true));
        assertThrows(NullPointerException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, null, p -> true));
        assertThrows(NullPointerException.class, () ->
            StandTileSelector.select(grid, pos, pos, Set.of(), 4.5, null, 0.5, 0.5, 0.5, p -> true, null));
    }
}
