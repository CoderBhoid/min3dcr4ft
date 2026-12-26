package dev.mine3d.spatial;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpatialMemoryStoreTest {
    private static final DimensionId OVERWORLD = new DimensionId("minecraft:overworld");

    private static int[] uniformHeights(int value) {
        int[] heights = new int[SpatialCell.HEIGHTMAP_LENGTH];
        Arrays.fill(heights, value);
        return heights;
    }

    private static SpatialCell cellWithVoxels(
        CellKey key,
        int[] heights,
        List<SurfaceColumn> columns,
        Set<FeatureTag> features,
        Map<BlockPos3i, InteractableRecord> interactables,
        Map<BlockPos3i, HazardMarker> hazards,
        Map<String, EntitySighting> entities,
        long tick
    ) {
        return new SpatialCell(key, heights, columns, features, interactables, hazards, entities, tick, "agent-1");
    }

    @Test
    void stackedSectionsNeverOverwriteAndInPlaceOverwriteKeepsSizeConstant() {
        SpatialMemoryStore store = new SpatialMemoryStore();
        CellKey surfaceKey = new CellKey(OVERWORLD, 0, 4, 0);
        CellKey caveKey = new CellKey(OVERWORLD, 0, 1, 0);

        store.observe(cellWithVoxels(caveKey, uniformHeights(20), List.of(), Set.of(new FeatureTag("cave")), Map.of(), Map.of(), Map.of(), 10L));
        store.observe(cellWithVoxels(surfaceKey, uniformHeights(64), List.of(), Set.of(new FeatureTag("flat_clearing")), Map.of(), Map.of(), Map.of(), 11L));
        assertEquals(2, store.cellCount());

        store.observe(cellWithVoxels(surfaceKey, uniformHeights(65), List.of(), Set.of(new FeatureTag("flat_clearing")), Map.of(), Map.of(), Map.of(), 12L));
        assertEquals(2, store.cellCount());
        assertEquals(20, store.getCell(caveKey).orElseThrow().topYAt(0, 0));
        assertEquals(65, store.getCell(surfaceKey).orElseThrow().topYAt(0, 0));
    }

    @Test
    void writeGateIgnoresLeafDecayAndMobDriftWhileEmittingSalientAlerts() {
        SpatialMemoryStore store = new SpatialMemoryStore();
        CellKey key = new CellKey(OVERWORLD, 0, 4, 0);
        BlockPos3i blueprintPos = new BlockPos3i(3, 65, 3);
        BlockPos3i chestA = new BlockPos3i(4, 65, 4);
        BlockPos3i chestB = new BlockPos3i(5, 65, 4);
        BlockPos3i lavaPos = new BlockPos3i(6, 65, 4);

        List<SalienceAlert> listenerAlerts = new ArrayList<>();
        store.addAlertListener(alert -> {
            assertTrue(store.cellCount() >= 1);
            store.queryArea(OVERWORLD, new BlockPos3i(0, 64, 0), 32, null);
            listenerAlerts.add(alert);
        });

        store.registerBuildMask(key, new ActiveBuildMask(Map.of(blueprintPos, "minecraft:oak_planks")));
        store.registerSiteMask(new PlannedSiteMask(
            "site-1",
            Set.of(
                new BlockPos3i(8, 65, 8),
                new BlockPos3i(9, 65, 8),
                new BlockPos3i(10, 65, 8)
            ),
            3
        ));

        SpatialCell initial = cellWithVoxels(
            key,
            uniformHeights(64),
            List.of(
                new SurfaceColumn(2, 2, List.of(new ExposedVoxel(68, "minecraft:oak_leaves", false, false, false))),
                new SurfaceColumn(3, 3, List.of(new ExposedVoxel(65, "minecraft:oak_planks", true, false, false))),
                new SurfaceColumn(8, 8, List.of(new ExposedVoxel(65, "minecraft:oak_log", true, false, false))),
                new SurfaceColumn(9, 8, List.of(new ExposedVoxel(65, "minecraft:oak_log", true, false, false))),
                new SurfaceColumn(10, 8, List.of(new ExposedVoxel(65, "minecraft:oak_log", true, false, false)))
            ),
            Set.of(),
            Map.of(chestA, new InteractableRecord(chestA, InteractableKind.CHEST, "minecraft:chest", Map.of("minecraft:iron_ingot", 2), 10L)),
            Map.of(),
            Map.of("mob-1", new EntitySighting("mob-1", "minecraft:sheep", new BlockPos3i(1, 65, 1), 10L, 100L)),
            10L
        );

        List<SalienceAlert> firstAlerts = store.observe(initial);
        assertEquals(List.of(new SalienceAlert.CellFirstObserved(key, 10L)), firstAlerts);

        SpatialCell noisy = cellWithVoxels(
            key,
            uniformHeights(64),
            List.of(
                new SurfaceColumn(3, 3, List.of(new ExposedVoxel(65, "minecraft:oak_planks", true, false, false))),
                new SurfaceColumn(8, 8, List.of(new ExposedVoxel(65, "minecraft:oak_log", true, false, false))),
                new SurfaceColumn(9, 8, List.of(new ExposedVoxel(65, "minecraft:oak_log", true, false, false))),
                new SurfaceColumn(10, 8, List.of(new ExposedVoxel(65, "minecraft:oak_log", true, false, false)))
            ),
            Set.of(),
            Map.of(chestA, new InteractableRecord(chestA, InteractableKind.CHEST, "minecraft:chest", Map.of("minecraft:iron_ingot", 2), 20L)),
            Map.of(),
            Map.of("mob-1", new EntitySighting("mob-1", "minecraft:sheep", new BlockPos3i(3, 65, 2), 20L, 100L)),
            20L
        );
        assertTrue(store.observe(noisy).isEmpty());

        SpatialCell changed = cellWithVoxels(
            key,
            uniformHeights(64),
            List.of(
                new SurfaceColumn(3, 3, List.of(new ExposedVoxel(65, "minecraft:cobblestone", true, false, false)))
            ),
            Set.of(),
            Map.of(chestB, new InteractableRecord(chestB, InteractableKind.CHEST, "minecraft:chest", Map.of("minecraft:iron_ingot", 2), 30L)),
            Map.of(lavaPos, new HazardMarker(lavaPos, HazardKind.LAVA, 4, 30L)),
            Map.of(),
            30L
        );
        List<SalienceAlert> alerts = store.observe(changed);

        assertTrue(alerts.stream().anyMatch(a -> a instanceof SalienceAlert.HazardAppeared h && h.hazard().pos().equals(lavaPos)));
        assertTrue(alerts.stream().anyMatch(a -> a instanceof SalienceAlert.InteractableChanged c
            && c.pos().equals(chestB) && c.kind() == InteractableKind.CHEST && c.change() == SalienceAlert.ChangeKind.MOVED));
        assertTrue(alerts.stream().anyMatch(a -> a instanceof SalienceAlert.BlueprintBlockModified b
            && b.pos().equals(blueprintPos) && b.expectedBlockId().equals("minecraft:oak_planks") && b.actualBlockId().equals("minecraft:cobblestone")));
        assertTrue(alerts.stream().anyMatch(a -> a instanceof SalienceAlert.PlannedSiteCleared p
            && p.siteId().equals("site-1") && p.removedBlocks() == 3));
        assertEquals(firstAlerts.size() + alerts.size(), listenerAlerts.size());
    }

    @Test
    void writeGateEmitsContentsChangedAndFirstObservedHazards() {
        CellKey key = new CellKey(OVERWORLD, 0, 4, 0);
        BlockPos3i chestPos = new BlockPos3i(4, 65, 4);
        BlockPos3i hazardPos = new BlockPos3i(7, 65, 7);
        HazardMarker marker = new HazardMarker(hazardPos, HazardKind.FIRE, 2, 1L);

        SpatialCell first = cellWithVoxels(
            key, uniformHeights(64), List.of(), Set.of(),
            Map.of(chestPos, new InteractableRecord(chestPos, InteractableKind.CHEST, "minecraft:chest", Map.of("minecraft:coal", 1), 1L)),
            Map.of(hazardPos, marker),
            Map.of(), 1L
        );
        List<SalienceAlert> initialAlerts = WriteGateDiff.diff(null, first, null, null, 1L);
        assertEquals(2, initialAlerts.size());
        assertEquals(new SalienceAlert.CellFirstObserved(key, 1L), initialAlerts.get(0));
        assertEquals(new SalienceAlert.HazardAppeared(key, marker, 1L), initialAlerts.get(1));

        SpatialCell updated = cellWithVoxels(
            key, uniformHeights(64), List.of(), Set.of(),
            Map.of(chestPos, new InteractableRecord(chestPos, InteractableKind.CHEST, "minecraft:chest", Map.of("minecraft:coal", 5), 2L)),
            Map.of(hazardPos, marker),
            Map.of(), 2L
        );
        List<SalienceAlert> diff = WriteGateDiff.diff(first, updated, null, null, 2L);
        assertEquals(
            List.of(new SalienceAlert.InteractableChanged(key, chestPos, InteractableKind.CHEST, SalienceAlert.ChangeKind.CONTENTS_CHANGED, 2L)),
            diff
        );
    }

    @Test
    void findFlatSiteUsesHighestSectionAndQueryAreaFiltersByFeature() {
        SpatialMemoryStore store = new SpatialMemoryStore();
        CellKey caveKey = new CellKey(OVERWORLD, 0, 1, 0);
        CellKey surfaceKey = new CellKey(OVERWORLD, 0, 4, 0);
        CellKey farKey = new CellKey(OVERWORLD, 10, 4, 0);

        int[] unevenCave = uniformHeights(20);
        unevenCave[0] = 30;
        unevenCave[1] = 17;

        int[] flatSurface = uniformHeights(64);
        flatSurface[0] = 65;

        store.observe(cellWithVoxels(caveKey, unevenCave, List.of(), Set.of(new FeatureTag("cave")), Map.of(), Map.of(), Map.of(), 1L));
        store.observe(cellWithVoxels(surfaceKey, flatSurface, List.of(), Set.of(new FeatureTag("flat_clearing")), Map.of(), Map.of(), Map.of(), 2L));
        store.observe(cellWithVoxels(farKey, uniformHeights(70), List.of(), Set.of(new FeatureTag("flat_clearing")), Map.of(), Map.of(), Map.of(), 3L));

        Optional<BlockPos3i> site = store.findFlatSite(OVERWORLD, 4, 4, 1);
        assertTrue(site.isPresent());
        assertTrue(site.get().y() >= 64);

        List<SpatialCell> nearby = store.queryArea(OVERWORLD, new BlockPos3i(8, 64, 8), 24, new FeatureTag("flat_clearing"));
        assertEquals(1, nearby.size());
        assertEquals(surfaceKey, nearby.get(0).key());
    }

    @Test
    void concurrentMultiAgentEgoViewsAreIndependentAndCarryDualFrames() throws Exception {
        SpatialMemoryStore store = new SpatialMemoryStore();
        CellKey key = new CellKey(OVERWORLD, 0, 4, 0);
        BlockPos3i voxelPos = new BlockPos3i(8, 64, 0);
        BlockPos3i chestPos = new BlockPos3i(10, 64, 0);
        BlockPos3i hazardPos = new BlockPos3i(0, 64, 10);

        store.observe(cellWithVoxels(
            key,
            uniformHeights(64),
            List.of(new SurfaceColumn(8, 0, List.of(new ExposedVoxel(64, "minecraft:stone", true, false, false)))),
            Set.of(),
            Map.of(chestPos, new InteractableRecord(chestPos, InteractableKind.CHEST, "minecraft:chest", Map.of(), 10L)),
            Map.of(hazardPos, new HazardMarker(hazardPos, HazardKind.CACTUS, 2, 10L)),
            Map.of(),
            10L
        ));
        store.tagLandmark(new Landmark("camp", OVERWORLD, new BlockPos3i(40, 64, 0), "Main camp"));

        EntitySighting freshMob = new EntitySighting("e1", "minecraft:cow", new BlockPos3i(30, 64, 0), 95L, 20L);
        EntitySighting staleMob = new EntitySighting("e2", "minecraft:pig", new BlockPos3i(32, 64, 0), 10L, 20L);

        InnerShell inner = new InnerShell(List.of(
            new InnerShell.InnerCell(new BlockPos3i(0, 64, 0), "minecraft:grass_block", true, true, 0, 4, false, null, null)
        ));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<EgoView> agentA = () -> store.buildEgoView(
                new BlockPos3i(0, 64, 0), Facing.EAST, OVERWORLD, inner, List.of(freshMob, staleMob), 100L
            );
            Callable<EgoView> agentB = () -> store.buildEgoView(
                new BlockPos3i(0, 64, 0), Facing.SOUTH, OVERWORLD, inner, List.of(freshMob, staleMob), 100L
            );
            List<Future<EgoView>> futures = pool.invokeAll(List.of(agentA, agentB));
            EgoView viewA = futures.get(0).get();
            EgoView viewB = futures.get(1).get();

            assertEquals(1, viewA.midVoxels().size());
            assertEquals(voxelPos, viewA.midVoxels().get(0).pos());
            assertEquals(new RelativeVec3(8, 0, 0), viewA.midVoxels().get(0).rel());
            assertEquals(new RelativeVec3(0, -8, 0), viewB.midVoxels().get(0).rel());
            assertNotEquals(viewA.midVoxels().get(0).rel(), viewB.midVoxels().get(0).rel());

            assertEquals(1, viewA.midInteractables().size());
            assertEquals(chestPos, viewA.midInteractables().get(0).pos());
            assertEquals(1, viewA.midHazards().size());
            assertEquals(hazardPos, viewA.midHazards().get(0).pos());

            assertEquals(1, viewA.landmarks().size());
            assertEquals("camp", viewA.landmarks().get(0).name());
            assertEquals(new RelativeVec3(40, 0, 0), viewA.landmarks().get(0).rel());

            assertEquals(1, viewA.entities().size());
            assertEquals("e1", viewA.entities().get(0).entityId());
            assertEquals(new RelativeVec3(30, 0, 0), viewA.entities().get(0).rel());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void snapshotAndLoadFromRoundTripCellsAndLandmarks() {
        SpatialMemoryStore source = new SpatialMemoryStore();
        CellKey key = new CellKey(OVERWORLD, 2, 4, -1);
        source.observe(cellWithVoxels(key, uniformHeights(66), List.of(), Set.of(new FeatureTag("base")), Map.of(), Map.of(), Map.of(), 42L));
        source.tagLandmark(new Landmark("home", OVERWORLD, new BlockPos3i(32, 66, -16), "Bed"));

        SpatialWorldSnapshot snapshot = source.snapshot();
        SpatialMemoryStore restored = new SpatialMemoryStore();
        restored.loadFrom(snapshot);

        assertEquals(1, restored.cellCount());
        assertEquals(66, restored.getCell(key).orElseThrow().topYAt(0, 0));
        assertEquals("Bed", restored.getLandmark("home").orElseThrow().notes());
        restored.removeLandmark("home");
        assertFalse(restored.getLandmark("home").isPresent());
        assertTrue(restored.listLandmarks().isEmpty());
    }
}
