package dev.mine3d.bridge.mcp;

import dev.mine3d.bridge.runtime.BodyStatusSnapshot;
import dev.mine3d.bridge.runtime.InventorySlot;
import dev.mine3d.bridge.runtime.PlayerStatusSnapshot;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.EntitySighting;
import dev.mine3d.spatial.ExposedVoxel;
import dev.mine3d.spatial.Facing;
import dev.mine3d.spatial.FeatureTag;
import dev.mine3d.spatial.HazardKind;
import dev.mine3d.spatial.HazardMarker;
import dev.mine3d.spatial.InteractableKind;
import dev.mine3d.spatial.InteractableRecord;
import dev.mine3d.spatial.Landmark;
import dev.mine3d.spatial.RelativeVec3;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SurfaceColumn;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompactViewFormatterTest {
    private static final DimensionId OVERWORLD = new DimensionId("minecraft:overworld");

    @Test
    void bodyStatusIdleFactoryReturnsIdleDefaults() {
        BodyStatusSnapshot idle = BodyStatusSnapshot.idle();
        assertEquals("IDLE", idle.state());
        assertEquals("none", idle.goalSummary());
        assertNull(idle.currentWaypoint());
        assertEquals(0, idle.remainingWaypoints());
        assertEquals(0, idle.stuckRetries());
        assertNull(idle.activeReflex());
        assertNull(idle.lastInterruptReason());
        assertEquals(0L, idle.goalElapsedTicks());
    }

    @Test
    void formatEgoViewBoundsHeavySceneAndRendersAllGridSymbols() {
        BlockPos3i origin = new BlockPos3i(10, 64, -5);
        List<EgoView.EgoInnerEntry> inner = new ArrayList<>();
        for (int f = -5; f <= 5; f++) {
            for (int r = -5; r <= 5; r++) {
                for (int u = -4; u <= 4; u++) {
                    if (u >= 0) {
                        continue;
                    }
                    if ((f == 2 && r == -1 && u == -1) || (f == 3 && r == 0 && u == -1)) {
                        continue;
                    }
                    inner.add(new EgoView.EgoInnerEntry(
                        new RelativeVec3(f, r, u),
                        origin.add(f, u, r),
                        u == -1 ? "minecraft:grass_block" : "minecraft:stone",
                        u == -1,
                        u == -1,
                        0,
                        u == -1 ? 3 : 0,
                        false,
                        null,
                        null
                    ));
                }
            }
        }
        inner.add(new EgoView.EgoInnerEntry(new RelativeVec3(0, 0, 0), origin, "minecraft:lava", false, false, 5, 0, true, HazardKind.LAVA, null));
        inner.add(new EgoView.EgoInnerEntry(new RelativeVec3(1, 0, 0), origin.add(1, 0, 0), "minecraft:stone", false, true, 0, 0, false, null, null));
        inner.add(new EgoView.EgoInnerEntry(new RelativeVec3(2, 0, 0), origin.add(2, 0, 0), "minecraft:grass_block", true, true, 0, 3, false, null, null));
        inner.add(new EgoView.EgoInnerEntry(new RelativeVec3(3, 0, -2), origin.add(3, -2, 0), "minecraft:dirt", true, true, 0, 3, false, null, null));
        inner.add(new EgoView.EgoInnerEntry(new RelativeVec3(3, 1, 0), origin.add(3, 0, 1), "minecraft:water", false, false, 0, 3, true, null, null));
        inner.add(new EgoView.EgoInnerEntry(new RelativeVec3(4, 0, -1), origin.add(4, -1, 0), "minecraft:lava", false, false, 0, 2, true, HazardKind.LAVA, null));
        inner.add(new EgoView.EgoInnerEntry(new RelativeVec3(4, 0, 0), origin.add(4, 0, 0), "minecraft:stone", false, true, 0, 0, false, null, null));
        inner.add(new EgoView.EgoInnerEntry(new RelativeVec3(4, 1, 0), origin.add(4, 0, 1), "minecraft:air", false, false, 4, 3, false, null, null));
        inner.add(new EgoView.EgoInnerEntry(new RelativeVec3(2, -1, 0), origin.add(2, 0, -1), "minecraft:air", false, false, 2, 3, false, null, null));

        List<EgoView.EgoMidVoxel> mid = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            mid.add(new EgoView.EgoMidVoxel(
                new RelativeVec3(6 + (i % 15), (i % 11) - 5, 0),
                origin.add(6 + (i % 15), 0, (i % 11) - 5),
                i % 5 == 0 ? "minecraft:water" : "minecraft:stone",
                i % 2 == 0,
                i % 5 == 0,
                i % 17 == 0
            ));
        }

        List<EgoView.EgoInteractable> interactables = new ArrayList<>();
        List<EgoView.EgoHazard> hazards = new ArrayList<>();
        List<EgoView.EgoEntity> entities = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            interactables.add(new EgoView.EgoInteractable(
                new RelativeVec3(i + 1, i % 5, 0),
                origin.add(i + 1, 0, i % 5),
                InteractableKind.CHEST,
                "minecraft:chest",
                Map.of("minecraft:oak_log", i + 1),
                500L
            ));
            hazards.add(new EgoView.EgoHazard(
                new RelativeVec3(i + 2, -(i % 4), 0),
                origin.add(i + 2, 0, -(i % 4)),
                HazardKind.LAVA,
                3,
                500L
            ));
            entities.add(new EgoView.EgoEntity(
                "ent-" + i,
                "minecraft:zombie",
                new RelativeVec3(i + 1, i % 3, 0),
                origin.add(i + 1, 0, i % 3),
                500L,
                100L
            ));
        }
        List<EgoView.EgoLandmark> landmarks = List.of(
            new EgoView.EgoLandmark("base", new RelativeVec3(-2, 1, 0), origin.add(-2, 0, 1), "home camp")
        );

        EgoView view = new EgoView(origin, Facing.EAST, OVERWORLD, 500L, inner, mid, interactables, hazards, landmarks, entities);
        PlayerStatusSnapshot status = new PlayerStatusSnapshot(
            OVERWORLD, origin, -90f, 0f, Facing.EAST,
            18.5, 20.0, 17, 4.0f, 300, 300, false,
            "survival", 0, List.of(new InventorySlot(0, "minecraft:torch", 32)), 500L, "local:w"
        );
        BodyStatusSnapshot body = new BodyStatusSnapshot(
            "TRAVELING", "TravelTo(20,64,10)", new BlockPos3i(14, 64, 0), 6, 1, "AVOID_LAVA", null, 45L
        );

        String out = CompactViewFormatter.formatEgoView(view, status, body, CompactViewFormatter.DEFAULT_EGO_MAX_CHARS);
        assertTrue(out.length() <= CompactViewFormatter.DEFAULT_EGO_MAX_CHARS, "length was " + out.length());
        for (char symbol : new char[]{'@', '.', '#', '^', 'v', '!', '~'}) {
            assertTrue(out.indexOf(symbol) >= 0, () -> "Missing symbol '" + symbol + "' in:\n" + out);
        }
        assertTrue(out.contains("TRAVELING"), out);
        assertTrue(out.contains("18.5"), out);
        assertTrue(out.contains("Hazards:"), out);
        assertTrue(out.contains("Interactables:"), out);
        assertTrue(out.contains("Entities:"), out);
        assertTrue(out.contains("Landmarks:"), out);
        assertTrue(out.contains("Mid:"), out);

        String rowF4 = extractGridRow(out, 4);
        assertEquals('!', rowF4.charAt(5), "Hazard at up=-1 must beat wall at up=0: " + rowF4);
        assertEquals('!', rowF4.charAt(6), "dropDepth>=4 must render '!': " + rowF4);
        String rowF3 = extractGridRow(out, 3);
        assertEquals('v', rowF3.charAt(5), "Safe drop supporting block at up=-2 should render 'v': " + rowF3);
        assertEquals('~', rowF3.charAt(6), "Fluid should render '~': " + rowF3);
        String rowF2 = extractGridRow(out, 2);
        assertEquals('v', rowF2.charAt(4), "dropDepth 1..3 should render 'v': " + rowF2);
        assertEquals('^', rowF2.charAt(5), "Step-up block at up=0 (walkable) should render '^': " + rowF2);
        String rowF1 = extractGridRow(out, 1);
        assertEquals('#', rowF1.charAt(5), "Blocking wall should render '#': " + rowF1);
        assertEquals('.', rowF1.charAt(4), "Flat walkable supporting block at up=-1 should render '.': " + rowF1);
        String rowF0 = extractGridRow(out, 0);
        assertEquals('@', rowF0.charAt(5), "Self must always render '@': " + rowF0);

        String tight = CompactViewFormatter.formatEgoView(view, null, null, 64);
        assertTrue(tight.length() <= 64, "tight length was " + tight.length());
        assertTrue(tight.endsWith("[truncated]"), tight);
    }

    @Test
    void formatSpatialMapBoundsFiftyCellsAndIncludesSummaryAndOmittedFooter() {
        BlockPos3i center = new BlockPos3i(0, 64, 0);
        List<SpatialCell> cells = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            int cx = i - 25;
            int[] heights = new int[SpatialCell.HEIGHTMAP_LENGTH];
            Arrays.fill(heights, 64 + (i % 5));
            heights[0] = SpatialCell.EMPTY_TOP_Y;
            heights[1] = 60;
            BlockPos3i cellPos = new BlockPos3i(cx * 16 + 2, 64, 2);
            List<SurfaceColumn> cols = List.of(
                new SurfaceColumn(0, 0, List.of(
                    new ExposedVoxel(64, "minecraft:grass_block", true, false, false),
                    new ExposedVoxel(63, "minecraft:grass_block", true, false, false),
                    new ExposedVoxel(62, "minecraft:stone", true, false, false),
                    new ExposedVoxel(61, "minecraft:oak_log", false, false, false),
                    new ExposedVoxel(60, "minecraft:sand", true, false, false)
                ))
            );
            cells.add(new SpatialCell(
                new CellKey(OVERWORLD, cx, 4, 0),
                heights,
                cols,
                Set.of(
                    new FeatureTag("clearing"),
                    new FeatureTag("biome_forest"),
                    new FeatureTag("riverbank"),
                    new FeatureTag("plateau_" + i)
                ),
                Map.of(
                    cellPos, new InteractableRecord(cellPos, InteractableKind.CHEST, "minecraft:chest", Map.of(), 10L),
                    cellPos.add(2, 0, 0), new InteractableRecord(cellPos.add(2, 0, 0), InteractableKind.FURNACE, "minecraft:furnace", Map.of(), 10L)
                ),
                Map.of(
                    cellPos.add(1, 0, 0), new HazardMarker(cellPos.add(1, 0, 0), HazardKind.LAVA, 4, 10L),
                    cellPos.add(1, 0, 1), new HazardMarker(cellPos.add(1, 0, 1), HazardKind.FIRE, 2, 10L)
                ),
                Map.of("e" + i, new EntitySighting("e" + i, "minecraft:sheep", cellPos, 10L, 60L)),
                10L,
                "agent-1"
            ));
        }
        List<Landmark> landmarks = List.of(
            new Landmark("origin_camp", OVERWORLD, new BlockPos3i(2, 64, 3), "safe shelter"),
            new Landmark("quarry", OVERWORLD, new BlockPos3i(32, 60, 0), "")
        );

        String out = CompactViewFormatter.formatSpatialMap(
            OVERWORLD, center, 128, cells, landmarks, CompactViewFormatter.DEFAULT_MAP_MAX_CHARS
        );
        assertTrue(out.length() <= CompactViewFormatter.DEFAULT_MAP_MAX_CHARS, "length was " + out.length());
        assertTrue(out.contains("(0,4,0)"), out);
        assertTrue(out.contains("y[60.."), out);
        assertTrue(out.contains("grass_block"), out);
        assertTrue(!out.contains("minecraft:grass_block"), out);
        assertTrue(out.contains("hazards="), out);
        assertTrue(out.contains("origin_camp@(2,64,3) [safe shelter]"), out);
        assertTrue(out.contains("quarry@(32,60,0)"), out);
        assertTrue(out.contains("omitted"), out);

        String tight = CompactViewFormatter.formatSpatialMap(OVERWORLD, center, 128, cells, landmarks, 64);
        assertTrue(tight.length() <= 64, "tight length was " + tight.length());
    }

    private static String extractGridRow(String formatted, int forward) {
        String prefix = (forward >= 0 ? "+" + forward : String.valueOf(forward)) + "|";
        for (String line : formatted.split("\n")) {
            if (line.startsWith(prefix)) {
                int end = line.indexOf('|', prefix.length());
                return line.substring(prefix.length(), end);
            }
        }
        throw new AssertionError("Missing row " + prefix + " in:\n" + formatted);
    }
}
