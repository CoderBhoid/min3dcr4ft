package dev.mine3d.spatial;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class WriteGateDiff {
    static final Comparator<BlockPos3i> POS_ORDER =
        Comparator.comparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::y)
            .thenComparingInt(BlockPos3i::z);

    private static final String AIR_BLOCK_ID = "minecraft:air";

    private WriteGateDiff() {
    }

    public static List<SalienceAlert> diff(
        SpatialCell previous,
        SpatialCell next,
        ActiveBuildMask buildMask,
        PlannedSiteMask siteMask,
        long tick
    ) {
        Objects.requireNonNull(next, "next");
        CellKey key = next.key();
        if (previous != null && !previous.key().equals(key)) {
            throw new IllegalArgumentException("CellKey mismatch: " + previous.key() + " vs " + key);
        }

        List<SalienceAlert> alerts = new ArrayList<>();
        if (previous == null) {
            alerts.add(new SalienceAlert.CellFirstObserved(key, tick));
            next.hazards().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(POS_ORDER))
                .forEach(entry -> alerts.add(new SalienceAlert.HazardAppeared(key, entry.getValue(), tick)));
            return List.copyOf(alerts);
        }

        diffHazards(previous, next, tick, alerts);
        diffInteractables(previous, next, tick, alerts);

        boolean checkBuild = buildMask != null && !buildMask.isEmpty();
        boolean checkSite = siteMask != null && !siteMask.isEmpty();
        if (checkBuild || checkSite) {
            Map<BlockPos3i, String> prevVoxels = indexVoxels(previous);
            Map<BlockPos3i, String> nextVoxels = indexVoxels(next);
            if (checkBuild) {
                diffBuildMask(key, prevVoxels, nextVoxels, buildMask, tick, alerts);
            }
            if (checkSite) {
                appendSiteDiff(key, prevVoxels, nextVoxels, siteMask, tick, alerts);
            }
        }

        return List.copyOf(alerts);
    }

    static List<SalienceAlert> diffSites(
        SpatialCell previous,
        SpatialCell next,
        List<PlannedSiteMask> siteMasks,
        long tick
    ) {
        if (previous == null || siteMasks.isEmpty()) {
            return List.of();
        }
        Map<BlockPos3i, String> prevVoxels = indexVoxels(previous);
        Map<BlockPos3i, String> nextVoxels = indexVoxels(next);
        List<SalienceAlert> alerts = new ArrayList<>();
        for (PlannedSiteMask siteMask : siteMasks) {
            if (siteMask != null && !siteMask.isEmpty()) {
                appendSiteDiff(next.key(), prevVoxels, nextVoxels, siteMask, tick, alerts);
            }
        }
        return List.copyOf(alerts);
    }

    private static void diffHazards(
        SpatialCell previous,
        SpatialCell next,
        long tick,
        List<SalienceAlert> alerts
    ) {
        Map<BlockPos3i, HazardMarker> prevHazards = previous.hazards();
        next.hazards().entrySet().stream()
            .sorted(Map.Entry.comparingByKey(POS_ORDER))
            .forEach(entry -> {
                HazardMarker prev = prevHazards.get(entry.getKey());
                HazardMarker curr = entry.getValue();
                if (prev == null || prev.kind() != curr.kind()) {
                    alerts.add(new SalienceAlert.HazardAppeared(next.key(), curr, tick));
                }
            });
    }

    private static void diffInteractables(
        SpatialCell previous,
        SpatialCell next,
        long tick,
        List<SalienceAlert> alerts
    ) {
        CellKey key = next.key();
        Map<BlockPos3i, InteractableRecord> prevMap = previous.interactables();
        Map<BlockPos3i, InteractableRecord> nextMap = next.interactables();

        List<InteractableRecord> removed = new ArrayList<>();
        List<InteractableRecord> added = new ArrayList<>();

        prevMap.entrySet().stream()
            .sorted(Map.Entry.comparingByKey(POS_ORDER))
            .forEach(entry -> {
                InteractableRecord prev = entry.getValue();
                InteractableRecord curr = nextMap.get(entry.getKey());
                if (curr == null) {
                    removed.add(prev);
                } else if (prev.kind() != curr.kind()) {
                    alerts.add(new SalienceAlert.InteractableChanged(
                        key, prev.pos(), prev.kind(), SalienceAlert.ChangeKind.REMOVED, tick
                    ));
                    alerts.add(new SalienceAlert.InteractableChanged(
                        key, curr.pos(), curr.kind(), SalienceAlert.ChangeKind.ADDED, tick
                    ));
                } else if (!prev.containerSummary().equals(curr.containerSummary())) {
                    alerts.add(new SalienceAlert.InteractableChanged(
                        key, curr.pos(), curr.kind(), SalienceAlert.ChangeKind.CONTENTS_CHANGED, tick
                    ));
                }
            });

        nextMap.entrySet().stream()
            .sorted(Map.Entry.comparingByKey(POS_ORDER))
            .forEach(entry -> {
                if (!prevMap.containsKey(entry.getKey())) {
                    added.add(entry.getValue());
                }
            });

        boolean[] matchedAdded = new boolean[added.size()];
        for (InteractableRecord prev : removed) {
            int matchIdx = -1;
            for (int i = 0; i < added.size(); i++) {
                if (!matchedAdded[i] && added.get(i).kind() == prev.kind()) {
                    matchIdx = i;
                    break;
                }
            }
            if (matchIdx >= 0) {
                matchedAdded[matchIdx] = true;
                InteractableRecord dest = added.get(matchIdx);
                alerts.add(new SalienceAlert.InteractableChanged(
                    key, dest.pos(), dest.kind(), SalienceAlert.ChangeKind.MOVED, tick
                ));
            } else {
                alerts.add(new SalienceAlert.InteractableChanged(
                    key, prev.pos(), prev.kind(), SalienceAlert.ChangeKind.REMOVED, tick
                ));
            }
        }
        for (int i = 0; i < added.size(); i++) {
            if (!matchedAdded[i]) {
                InteractableRecord curr = added.get(i);
                alerts.add(new SalienceAlert.InteractableChanged(
                    key, curr.pos(), curr.kind(), SalienceAlert.ChangeKind.ADDED, tick
                ));
            }
        }
    }

    private static void diffBuildMask(
        CellKey key,
        Map<BlockPos3i, String> prevVoxels,
        Map<BlockPos3i, String> nextVoxels,
        ActiveBuildMask buildMask,
        long tick,
        List<SalienceAlert> alerts
    ) {
        buildMask.expectedBlocks().entrySet().stream()
            .sorted(Map.Entry.comparingByKey(POS_ORDER))
            .forEach(entry -> {
                BlockPos3i pos = entry.getKey();
                if (!CellKey.fromBlockPos(key.dimension(), pos).equals(key)) {
                    return;
                }
                String expectedId = entry.getValue();
                String prevId = prevVoxels.get(pos);
                String nextId = nextVoxels.get(pos);
                if (!Objects.equals(prevId, nextId) && !Objects.equals(nextId, expectedId)) {
                    alerts.add(new SalienceAlert.BlueprintBlockModified(
                        key, pos, expectedId, nextId != null ? nextId : AIR_BLOCK_ID, tick
                    ));
                }
            });
    }

    private static void appendSiteDiff(
        CellKey key,
        Map<BlockPos3i, String> prevVoxels,
        Map<BlockPos3i, String> nextVoxels,
        PlannedSiteMask siteMask,
        long tick,
        List<SalienceAlert> alerts
    ) {
        int removed = 0;
        for (BlockPos3i pos : siteMask.positions()) {
            if (!CellKey.fromBlockPos(key.dimension(), pos).equals(key)) {
                continue;
            }
            if (prevVoxels.get(pos) != null && nextVoxels.get(pos) == null) {
                removed++;
            }
        }
        if (removed >= siteMask.minRemovedBlocks()) {
            alerts.add(new SalienceAlert.PlannedSiteCleared(key, siteMask.siteId(), removed, tick));
        }
    }

    private static Map<BlockPos3i, String> indexVoxels(SpatialCell cell) {
        int baseX = cell.key().cx() * SpatialCell.SECTION_SIZE;
        int baseZ = cell.key().cz() * SpatialCell.SECTION_SIZE;
        Map<BlockPos3i, String> map = new HashMap<>();
        for (SurfaceColumn column : cell.surfaceColumns()) {
            int worldX = baseX + column.localX();
            int worldZ = baseZ + column.localZ();
            for (ExposedVoxel voxel : column.voxels()) {
                map.put(new BlockPos3i(worldX, voxel.y(), worldZ), voxel.blockId());
            }
        }
        return map;
    }
}
