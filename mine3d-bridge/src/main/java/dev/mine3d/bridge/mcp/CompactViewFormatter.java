package dev.mine3d.bridge.mcp;

import dev.mine3d.bridge.runtime.BodyStatusSnapshot;
import dev.mine3d.bridge.runtime.PlayerStatusSnapshot;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.ExposedVoxel;
import dev.mine3d.spatial.FeatureTag;
import dev.mine3d.spatial.HazardMarker;
import dev.mine3d.spatial.InteractableRecord;
import dev.mine3d.spatial.Landmark;
import dev.mine3d.spatial.RelativeVec3;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SurfaceColumn;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

public final class CompactViewFormatter {
    public static final int DEFAULT_EGO_MAX_CHARS = 4096;
    public static final int DEFAULT_MAP_MAX_CHARS = 6144;

    private static final int GRID_RADIUS = 5;
    private static final int GRID_SIZE = GRID_RADIUS * 2 + 1;
    private static final int MAX_LIST_ITEMS = 8;
    private static final int MAX_LANDMARK_ITEMS = 6;
    private static final int MAX_MAP_LANDMARKS = 16;
    private static final int MAX_CELL_TAGS = 4;
    private static final String TRUNCATION_SUFFIX = "\n...[truncated]";

    private CompactViewFormatter() {
    }

    public static String formatEgoView(
        EgoView view,
        PlayerStatusSnapshot statusOrNull,
        BodyStatusSnapshot bodyOrNull,
        int maxChars
    ) {
        Objects.requireNonNull(view, "view");
        if (maxChars <= 0) {
            return "";
        }

        StringBuilder sb = new StringBuilder(Math.min(maxChars, 2048));
        sb.append("Ego pos=").append(fmtPos(view.agentPos()))
            .append(" facing=").append(view.facing().name())
            .append(" dim=").append(view.dimension().value())
            .append(" tick=").append(view.currentTick()).append('\n');

        if (statusOrNull != null) {
            sb.append("Vitals HP=").append(statusOrNull.health()).append('/').append(statusOrNull.maxHealth())
                .append(" food=").append(statusOrNull.foodLevel())
                .append(" air=").append(statusOrNull.airTicks()).append('/').append(statusOrNull.maxAirTicks())
                .append(" mode=").append(statusOrNull.gameMode());
            if (statusOrNull.underwater()) {
                sb.append(" underwater");
            }
            sb.append('\n');
        }

        if (bodyOrNull != null) {
            sb.append("Body state=").append(bodyOrNull.state())
                .append(" goal=").append(bodyOrNull.goalSummary());
            if (bodyOrNull.currentWaypoint() != null) {
                sb.append(" wp=").append(fmtPos(bodyOrNull.currentWaypoint()));
            }
            if (bodyOrNull.remainingWaypoints() > 0) {
                sb.append(" rem=").append(bodyOrNull.remainingWaypoints());
            }
            if (bodyOrNull.stuckRetries() > 0) {
                sb.append(" retries=").append(bodyOrNull.stuckRetries());
            }
            if (bodyOrNull.activeReflex() != null) {
                sb.append(" reflex=").append(bodyOrNull.activeReflex());
            }
            if (bodyOrNull.lastInterruptReason() != null) {
                sb.append(" interrupt=").append(bodyOrNull.lastInterruptReason());
            }
            if (bodyOrNull.goalElapsedTicks() > 0L) {
                sb.append(" elapsed=").append(bodyOrNull.goalElapsedTicks()).append('t');
            }
            sb.append('\n');
        }

        char[][] grid = buildEgoGrid(view.inner());
        for (int row = 0; row < GRID_SIZE; row++) {
            int forward = GRID_RADIUS - row;
            sb.append(forward >= 0 ? "+" : "").append(forward).append('|')
                .append(grid[row]).append("|\n");
        }
        sb.append("Legend: @=self .=walk #=wall ^=up v=drop !=hazard ~=fluid ' '=unmapped\n");

        appendEgoHazards(sb, view, maxChars);
        appendEgoInteractables(sb, view, maxChars);
        appendEgoEntities(sb, view, maxChars);
        appendEgoLandmarks(sb, view, maxChars);
        appendMidSummary(sb, view, maxChars);

        return truncate(sb.toString().stripTrailing(), maxChars);
    }

    public static String formatSpatialMap(
        DimensionId dimension,
        BlockPos3i center,
        int radius,
        List<SpatialCell> cells,
        List<Landmark> landmarks,
        int maxChars
    ) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(center, "center");
        Objects.requireNonNull(cells, "cells");
        Objects.requireNonNull(landmarks, "landmarks");
        if (maxChars <= 0) {
            return "";
        }

        List<SpatialCell> sortedCells = new ArrayList<>(cells);
        sortedCells.sort(Comparator
            .comparingLong((SpatialCell c) -> cellDistanceSq(c, center))
            .thenComparingInt(c -> c.key().cx())
            .thenComparingInt(c -> c.key().cy())
            .thenComparingInt(c -> c.key().cz()));

        String landmarksSection = formatMapLandmarks(landmarks, center, Math.max(0, maxChars / 4));

        StringBuilder sb = new StringBuilder(Math.min(maxChars, 4096));
        sb.append("Map dim=").append(dimension.value())
            .append(" center=").append(fmtPos(center))
            .append(" r=").append(radius)
            .append(" cells=").append(sortedCells.size()).append('\n');

        int added = 0;
        for (int i = 0; i < sortedCells.size(); i++) {
            String line = formatCellLine(sortedCells.get(i));
            int footerReserve = omittedLine(sortedCells.size() - i).length();
            if (sb.length() + line.length() + footerReserve + landmarksSection.length() > maxChars) {
                break;
            }
            sb.append(line);
            added++;
        }

        if (added < sortedCells.size()) {
            String footer = omittedLine(sortedCells.size() - added);
            if (sb.length() + footer.length() + landmarksSection.length() <= maxChars) {
                sb.append(footer);
            }
        }

        if (!landmarksSection.isEmpty() && sb.length() + landmarksSection.length() <= maxChars) {
            sb.append(landmarksSection);
        }

        return truncate(sb.toString().stripTrailing(), maxChars);
    }

    private static char[][] buildEgoGrid(List<EgoView.EgoInnerEntry> inner) {
        char[][] grid = new char[GRID_SIZE][GRID_SIZE];
        int[][] rank = new int[GRID_SIZE][GRID_SIZE];
        for (int row = 0; row < GRID_SIZE; row++) {
            Arrays.fill(grid[row], ' ');
            Arrays.fill(rank[row], Integer.MAX_VALUE);
        }
        grid[GRID_RADIUS][GRID_RADIUS] = '@';
        rank[GRID_RADIUS][GRID_RADIUS] = 0;

        for (EgoView.EgoInnerEntry entry : inner) {
            RelativeVec3 rel = entry.rel();
            int f = rel.forward();
            int r = rel.right();
            if (f < -GRID_RADIUS || f > GRID_RADIUS || r < -GRID_RADIUS || r > GRID_RADIUS) {
                continue;
            }
            if (f == 0 && r == 0) {
                continue;
            }
            int up = rel.up();
            int candidateRank;
            char symbol;
            if (up >= -1 && up <= 1 && (entry.hazard() != null || entry.dropDepth() >= 4)) {
                candidateRank = 1;
                symbol = '!';
            } else if (up >= -1 && up <= 1 && entry.fluid()) {
                candidateRank = 2;
                symbol = '~';
            } else if (up >= 0 && up <= 1 && !entry.walkable() && !entry.fluid() && entry.hazard() == null
                && ((entry.solidFooting() && entry.headroom() < 2) || (up == 0 && entry.dropDepth() == 0))) {
                candidateRank = 3;
                symbol = '#';
            } else if (up == 0 && entry.walkable()) {
                candidateRank = 4;
                symbol = '^';
            } else if (up == -1 && entry.walkable() && (entry.dropDepth() < 1 || entry.dropDepth() > 3)) {
                candidateRank = 5;
                symbol = '.';
            } else if ((up <= -2 && up >= -4 && entry.walkable()) || (entry.dropDepth() >= 1 && entry.dropDepth() <= 3)) {
                candidateRank = 6;
                symbol = 'v';
            } else if (up >= 1 && entry.walkable()) {
                candidateRank = 7;
                symbol = '^';
            } else {
                continue;
            }
            int row = GRID_RADIUS - f;
            int col = r + GRID_RADIUS;
            if (candidateRank < rank[row][col]) {
                rank[row][col] = candidateRank;
                grid[row][col] = symbol;
            }
        }
        return grid;
    }

    private static void appendEgoHazards(StringBuilder sb, EgoView view, int maxChars) {
        record HazardItem(RelativeVec3 rel, String text) {
        }
        Set<BlockPos3i> seen = new HashSet<>();
        List<HazardItem> items = new ArrayList<>();
        for (EgoView.EgoHazard h : view.midHazards()) {
            seen.add(h.pos());
            items.add(new HazardItem(h.rel(), h.kind().name() + "(s" + h.severity() + ")@" + fmtRel(h.rel())));
        }
        for (EgoView.EgoInnerEntry e : view.inner()) {
            if (e.hazard() != null && seen.add(e.pos())) {
                items.add(new HazardItem(e.rel(), e.hazard().name() + "@" + fmtRel(e.rel())));
            }
        }
        items.sort(Comparator.comparingInt((HazardItem i) -> relDistSq(i.rel())).thenComparing(HazardItem::text));
        appendSectionLine(sb, "Hazards:", items.stream().map(HazardItem::text).toList(), MAX_LIST_ITEMS, maxChars);
    }

    private static void appendEgoInteractables(StringBuilder sb, EgoView view, int maxChars) {
        record IntItem(RelativeVec3 rel, String text) {
        }
        Set<BlockPos3i> seen = new HashSet<>();
        List<IntItem> items = new ArrayList<>();
        for (EgoView.EgoInteractable it : view.midInteractables()) {
            seen.add(it.pos());
            StringBuilder desc = new StringBuilder();
            desc.append(it.kind().name()).append('(').append(stripMc(it.blockId())).append(")@").append(fmtRel(it.rel()));
            if (!it.containerSummary().isEmpty()) {
                List<Map.Entry<String, Integer>> top = it.containerSummary().entrySet().stream()
                    .sorted(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed()
                        .thenComparing(Map.Entry::getKey))
                    .limit(2)
                    .toList();
                desc.append('[');
                for (int i = 0; i < top.size(); i++) {
                    if (i > 0) {
                        desc.append(',');
                    }
                    desc.append(stripMc(top.get(i).getKey())).append('x').append(top.get(i).getValue());
                }
                desc.append(']');
            }
            items.add(new IntItem(it.rel(), desc.toString()));
        }
        for (EgoView.EgoInnerEntry e : view.inner()) {
            if (e.interactable() != null && seen.add(e.pos())) {
                items.add(new IntItem(e.rel(), e.interactable().name() + "(" + stripMc(e.blockId()) + ")@" + fmtRel(e.rel())));
            }
        }
        items.sort(Comparator.comparingInt((IntItem i) -> relDistSq(i.rel())).thenComparing(IntItem::text));
        appendSectionLine(sb, "Interactables:", items.stream().map(IntItem::text).toList(), MAX_LIST_ITEMS, maxChars);
    }

    private static void appendEgoEntities(StringBuilder sb, EgoView view, int maxChars) {
        List<EgoView.EgoEntity> sorted = new ArrayList<>(view.entities());
        sorted.sort(Comparator.comparingInt((EgoView.EgoEntity e) -> relDistSq(e.rel())).thenComparing(EgoView.EgoEntity::entityId));
        List<String> texts = sorted.stream()
            .map(e -> stripMc(e.type()) + ":" + e.entityId() + "@" + fmtRel(e.rel()))
            .toList();
        appendSectionLine(sb, "Entities:", texts, MAX_LIST_ITEMS, maxChars);
    }

    private static void appendEgoLandmarks(StringBuilder sb, EgoView view, int maxChars) {
        List<EgoView.EgoLandmark> sorted = new ArrayList<>(view.landmarks());
        sorted.sort(Comparator.comparingInt((EgoView.EgoLandmark l) -> relDistSq(l.rel())).thenComparing(EgoView.EgoLandmark::name));
        List<String> texts = sorted.stream()
            .map(l -> l.notes() == null || l.notes().isBlank()
                ? l.name() + "@" + fmtRel(l.rel())
                : l.name() + "@" + fmtRel(l.rel()) + " [" + l.notes() + "]")
            .toList();
        appendSectionLine(sb, "Landmarks:", texts, MAX_LANDMARK_ITEMS, maxChars);
    }

    private static void appendMidSummary(StringBuilder sb, EgoView view, int maxChars) {
        int walkable = 0;
        int fluid = 0;
        int hazardous = 0;
        for (EgoView.EgoMidVoxel v : view.midVoxels()) {
            if (v.walkable()) {
                walkable++;
            }
            if (v.fluid()) {
                fluid++;
            }
            if (v.hazardous()) {
                hazardous++;
            }
        }
        StringBuilder line = new StringBuilder();
        line.append("Mid: voxels=").append(view.midVoxels().size())
            .append(" walk=").append(walkable)
            .append(" fluid=").append(fluid)
            .append(" hazard=").append(hazardous);

        view.midHazards().stream()
            .min(Comparator.comparingInt(h -> relDistSq(h.rel())))
            .ifPresent(h -> line.append(" nearestHaz=").append(h.kind().name())
                .append('@').append(fmtRel(h.rel())));
        view.midInteractables().stream()
            .min(Comparator.comparingInt(it -> relDistSq(it.rel())))
            .ifPresent(it -> line.append(" nearestInt=").append(it.kind().name())
                .append('@').append(fmtRel(it.rel())));
        line.append('\n');

        if (sb.length() + line.length() <= maxChars) {
            sb.append(line);
        }
    }

    private static void appendSectionLine(
        StringBuilder sb,
        String label,
        List<String> items,
        int maxItems,
        int maxChars
    ) {
        if (items.isEmpty()) {
            String emptyLine = label + " none\n";
            if (sb.length() + emptyLine.length() <= maxChars) {
                sb.append(emptyLine);
            }
            return;
        }
        StringBuilder line = new StringBuilder(label);
        int shown = 0;
        int limit = Math.min(items.size(), maxItems);
        for (int i = 0; i < limit; i++) {
            String part = (i == 0 ? " " : ", ") + items.get(i);
            int remaining = items.size() - (i + 1);
            String more = remaining > 0 ? " (+" + remaining + " more)" : "";
            if (sb.length() + line.length() + part.length() + more.length() + 1 > maxChars) {
                break;
            }
            line.append(part);
            shown++;
        }
        if (shown < items.size()) {
            String more = " (+" + (items.size() - shown) + " more)";
            if (sb.length() + line.length() + more.length() + 1 <= maxChars) {
                line.append(more);
            }
        }
        line.append('\n');
        if (sb.length() + line.length() <= maxChars) {
            sb.append(line);
        }
    }

    private static String formatMapLandmarks(List<Landmark> landmarks, BlockPos3i center, int budget) {
        if (landmarks.isEmpty() || budget < 16) {
            return "";
        }
        List<Landmark> sorted = new ArrayList<>(landmarks);
        sorted.sort(Comparator.comparingLong((Landmark l) -> l.pos().distanceSquared(center))
            .thenComparing(Landmark::name));

        StringBuilder sb = new StringBuilder("Landmarks:\n");
        int shown = 0;
        int limit = Math.min(sorted.size(), MAX_MAP_LANDMARKS);
        for (int i = 0; i < limit; i++) {
            Landmark l = sorted.get(i);
            String line = l.name() + "@" + fmtPos(l.pos())
                + (l.notes().isBlank() ? "" : " [" + l.notes() + "]") + "\n";
            int rem = sorted.size() - (i + 1);
            String more = rem > 0 ? "(+" + rem + " landmarks omitted)\n" : "";
            if (sb.length() + line.length() + more.length() > budget) {
                break;
            }
            sb.append(line);
            shown++;
        }
        if (shown == 0) {
            return "";
        }
        if (shown < sorted.size()) {
            String more = "(+" + (sorted.size() - shown) + " landmarks omitted)\n";
            if (sb.length() + more.length() <= budget) {
                sb.append(more);
            }
        }
        return sb.toString();
    }

    private static String formatCellLine(SpatialCell cell) {
        int[] tops = cell.sectionTopYCopy();
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int y : tops) {
            if (y == SpatialCell.EMPTY_TOP_Y) {
                continue;
            }
            if (y < minY) {
                minY = y;
            }
            if (y > maxY) {
                maxY = y;
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append('(').append(cell.key().cx()).append(',')
            .append(cell.key().cy()).append(',')
            .append(cell.key().cz()).append(") ");
        if (minY == Integer.MAX_VALUE) {
            sb.append("y[empty]");
        } else {
            sb.append("y[").append(minY).append("..").append(maxY).append(']');
        }

        if (!cell.features().isEmpty()) {
            List<String> tags = cell.features().stream().map(FeatureTag::value).sorted().toList();
            sb.append(" tags=[");
            int tagLimit = Math.min(tags.size(), MAX_CELL_TAGS);
            for (int i = 0; i < tagLimit; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(tags.get(i));
            }
            if (tags.size() > tagLimit) {
                sb.append(",..");
            }
            sb.append(']');
        }

        Map<String, Integer> counts = new HashMap<>();
        for (SurfaceColumn col : cell.surfaceColumns()) {
            for (ExposedVoxel voxel : col.voxels()) {
                counts.merge(stripMc(voxel.blockId()), 1, Integer::sum);
            }
        }
        if (!counts.isEmpty()) {
            List<Map.Entry<String, Integer>> top = counts.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed()
                    .thenComparing(Map.Entry::getKey))
                .limit(3)
                .toList();
            sb.append(" top=[");
            for (int i = 0; i < top.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(top.get(i).getKey()).append(':').append(top.get(i).getValue());
            }
            sb.append(']');
        }

        if (!cell.hazards().isEmpty()) {
            Map<String, Integer> hazKinds = new TreeMap<>();
            for (HazardMarker marker : cell.hazards().values()) {
                hazKinds.merge(marker.kind().name(), 1, Integer::sum);
            }
            sb.append(" hazards=").append(cell.hazards().size()).append('(')
                .append(String.join(",", hazKinds.keySet())).append(')');
        }

        if (!cell.interactables().isEmpty()) {
            Map<String, Integer> intKinds = new TreeMap<>();
            for (InteractableRecord rec : cell.interactables().values()) {
                intKinds.merge(rec.kind().name(), 1, Integer::sum);
            }
            sb.append(" int=").append(cell.interactables().size()).append('(')
                .append(String.join(",", intKinds.keySet())).append(')');
        }

        if (!cell.entities().isEmpty()) {
            sb.append(" ent=").append(cell.entities().size());
        }

        sb.append('\n');
        return sb.toString();
    }

    private static String omittedLine(int count) {
        return "(+" + count + " cells omitted)\n";
    }

    private static long cellDistanceSq(SpatialCell cell, BlockPos3i center) {
        long dx = (long) cell.key().cx() * SpatialCell.SECTION_SIZE + 8 - center.x();
        long dy = (long) cell.key().cy() * SpatialCell.SECTION_SIZE + 8 - center.y();
        long dz = (long) cell.key().cz() * SpatialCell.SECTION_SIZE + 8 - center.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private static int relDistSq(RelativeVec3 rel) {
        return rel.forward() * rel.forward() + rel.right() * rel.right() + rel.up() * rel.up();
    }

    private static String stripMc(String id) {
        if (id == null) {
            return "";
        }
        return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
    }

    private static String fmtRel(RelativeVec3 rel) {
        return "(" + rel.forward() + "," + rel.right() + "," + rel.up() + ")";
    }

    private static String fmtPos(BlockPos3i pos) {
        return "(" + pos.x() + "," + pos.y() + "," + pos.z() + ")";
    }

    private static String truncate(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        if (maxChars <= 0) {
            return "";
        }
        if (maxChars <= TRUNCATION_SUFFIX.length()) {
            String compact = TRUNCATION_SUFFIX.stripLeading();
            return compact.substring(0, Math.min(maxChars, compact.length()));
        }
        int cutLimit = maxChars - TRUNCATION_SUFFIX.length();
        int lastNl = text.lastIndexOf('\n', cutLimit);
        if (lastNl > 0) {
            return text.substring(0, lastNl) + TRUNCATION_SUFFIX;
        }
        return text.substring(0, cutLimit) + TRUNCATION_SUFFIX;
    }
}
