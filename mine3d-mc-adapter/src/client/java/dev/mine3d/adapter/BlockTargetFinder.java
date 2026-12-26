package dev.mine3d.adapter;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.ExposedVoxel;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SpatialMemoryStore;
import dev.mine3d.spatial.SurfaceColumn;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

final class BlockTargetFinder {
    private static final int SECTION_SIZE = SpatialCell.SECTION_SIZE;

    private BlockTargetFinder() {
    }

    static List<BlockPos3i> findTargets(
        ClientLevel level,
        SpatialMemoryStore store,
        DimensionId dimension,
        BlockPos3i origin,
        Set<String> rawPatterns,
        int radius,
        int maxResults,
        BlockClassifier classifier
    ) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(rawPatterns, "rawPatterns");
        Objects.requireNonNull(classifier, "classifier");

        if (rawPatterns.isEmpty() || radius < 0 || maxResults <= 0) {
            return List.of();
        }
        List<String> patterns = normalizePatterns(rawPatterns);
        if (patterns.isEmpty()) {
            return List.of();
        }

        long radiusSq = (long) radius * radius;
        Set<BlockPos3i> matches = new LinkedHashSet<>();
        scanLoadedSections(level, origin, radius, radiusSq, patterns, classifier, matches);
        scanUnloadedMemory(level, store, dimension, origin, radius, radiusSq, patterns, matches);

        if (matches.isEmpty()) {
            return List.of();
        }
        List<BlockPos3i> sorted = new ArrayList<>(matches);
        sorted.sort(Comparator.comparingLong(origin::distanceSquared)
            .thenComparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::y)
            .thenComparingInt(BlockPos3i::z));
        if (sorted.size() > maxResults) {
            return List.copyOf(sorted.subList(0, maxResults));
        }
        return List.copyOf(sorted);
    }

    static boolean matchesItemPattern(ItemStack stack, String rawPattern, BlockClassifier classifier) {
        if (stack.isEmpty() || rawPattern == null) {
            return false;
        }
        String pattern = normalizePattern(rawPattern);
        if (pattern.isEmpty()) {
            return false;
        }
        if (pattern.startsWith("#")) {
            String tag = stripMinecraftNamespace(pattern.substring(1));
            return switch (tag) {
                case "logs" -> stack.is(ItemTags.LOGS);
                case "fences" -> Block.byItem(stack.getItem()).defaultBlockState().is(BlockTags.FENCES);
                case "walls" -> Block.byItem(stack.getItem()).defaultBlockState().is(BlockTags.WALLS);
                case "fence_gates" -> Block.byItem(stack.getItem()).defaultBlockState().is(BlockTags.FENCE_GATES);
                default -> false;
            };
        }
        String itemId = classifier.itemId(stack.getItem());
        if (pattern.startsWith("*")) {
            String suffix = pattern.substring(1);
            return !suffix.isEmpty() && itemId.endsWith(suffix);
        }
        String normalized = pattern.contains(":") ? pattern : "minecraft:" + pattern;
        return itemId.equals(normalized);
    }

    private static void scanLoadedSections(
        ClientLevel level,
        BlockPos3i origin,
        int radius,
        long radiusSq,
        List<String> patterns,
        BlockClassifier classifier,
        Set<BlockPos3i> matches
    ) {
        ClientChunkCache chunkSource = level.getChunkSource();
        int minCx = (origin.x() - radius) >> 4;
        int maxCx = (origin.x() + radius) >> 4;
        int minCz = (origin.z() - radius) >> 4;
        int maxCz = (origin.z() + radius) >> 4;
        int minCy = Math.max(level.getMinY(), origin.y() - radius) >> 4;
        int maxCy = Math.min(level.getMaxY(), origin.y() + radius) >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            int baseX = cx * SECTION_SIZE;
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) {
                    continue;
                }
                LevelChunkSection[] sections = chunk.getSections();
                int baseZ = cz * SECTION_SIZE;
                for (int cy = minCy; cy <= maxCy; cy++) {
                    int sectionIndex = level.getSectionIndexFromSectionY(cy);
                    if (sectionIndex < 0 || sectionIndex >= sections.length) {
                        continue;
                    }
                    LevelChunkSection section = sections[sectionIndex];
                    if (section == null || section.hasOnlyAir()) {
                        continue;
                    }
                    int baseY = cy * SECTION_SIZE;
                    for (int ly = 0; ly < SECTION_SIZE; ly++) {
                        int wy = baseY + ly;
                        long dy = wy - origin.y();
                        long dy2 = dy * dy;
                        if (dy2 > radiusSq) {
                            continue;
                        }
                        for (int lz = 0; lz < SECTION_SIZE; lz++) {
                            int wz = baseZ + lz;
                            long dz = wz - origin.z();
                            long dyz2 = dy2 + dz * dz;
                            if (dyz2 > radiusSq) {
                                continue;
                            }
                            for (int lx = 0; lx < SECTION_SIZE; lx++) {
                                int wx = baseX + lx;
                                long dx = wx - origin.x();
                                if (dyz2 + dx * dx > radiusSq) {
                                    continue;
                                }
                                BlockState state = section.getBlockState(lx, ly, lz);
                                if (state.isAir()) {
                                    continue;
                                }
                                if (matchesAnyState(state, patterns, classifier)) {
                                    matches.add(new BlockPos3i(wx, wy, wz));
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static void scanUnloadedMemory(
        ClientLevel level,
        SpatialMemoryStore store,
        DimensionId dimension,
        BlockPos3i origin,
        int radius,
        long radiusSq,
        List<String> patterns,
        Set<BlockPos3i> matches
    ) {
        List<SpatialCell> cells = store.queryArea(dimension, origin, radius, null);
        for (SpatialCell cell : cells) {
            int cx = cell.key().cx();
            int cz = cell.key().cz();
            if (level.hasChunk(cx, cz)) {
                continue;
            }
            int baseX = cx * SECTION_SIZE;
            int baseZ = cz * SECTION_SIZE;
            for (SurfaceColumn column : cell.surfaceColumns()) {
                int wx = baseX + column.localX();
                int wz = baseZ + column.localZ();
                for (ExposedVoxel voxel : column.voxels()) {
                    BlockPos3i pos = new BlockPos3i(wx, voxel.y(), wz);
                    if (origin.distanceSquared(pos) > radiusSq) {
                        continue;
                    }
                    if (matchesAnyId(voxel.blockId(), patterns)) {
                        matches.add(pos);
                    }
                }
            }
        }
    }

    private static boolean matchesAnyState(BlockState state, List<String> patterns, BlockClassifier classifier) {
        String cachedId = null;
        for (String pattern : patterns) {
            if (pattern.startsWith("#")) {
                String tag = stripMinecraftNamespace(pattern.substring(1));
                boolean matched = switch (tag) {
                    case "logs" -> state.is(BlockTags.LOGS);
                    case "fences" -> state.is(BlockTags.FENCES);
                    case "walls" -> state.is(BlockTags.WALLS);
                    case "fence_gates" -> state.is(BlockTags.FENCE_GATES);
                    default -> false;
                };
                if (matched) {
                    return true;
                }
                continue;
            }
            if (cachedId == null) {
                cachedId = classifier.blockId(state);
            }
            if (matchesNormalizedId(cachedId, pattern)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesAnyId(String blockId, List<String> patterns) {
        for (String pattern : patterns) {
            if (pattern.startsWith("#")) {
                String tag = stripMinecraftNamespace(pattern.substring(1));
                boolean matched = switch (tag) {
                    case "logs" -> blockId.endsWith("_log") || blockId.endsWith("_stem");
                    case "fences" -> blockId.endsWith("_fence");
                    case "walls" -> blockId.endsWith("_wall");
                    case "fence_gates" -> blockId.endsWith("_fence_gate");
                    default -> false;
                };
                if (matched) {
                    return true;
                }
                continue;
            }
            if (matchesNormalizedId(blockId, pattern)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesNormalizedId(String blockId, String pattern) {
        if (pattern.startsWith("*")) {
            String suffix = pattern.substring(1);
            return !suffix.isEmpty() && blockId.endsWith(suffix);
        }
        String normalized = pattern.contains(":") ? pattern : "minecraft:" + pattern;
        return blockId.equals(normalized);
    }

    private static List<String> normalizePatterns(Set<String> rawPatterns) {
        List<String> normalized = new ArrayList<>(rawPatterns.size());
        for (String raw : rawPatterns) {
            if (raw == null) {
                continue;
            }
            String p = normalizePattern(raw);
            if (!p.isEmpty()) {
                normalized.add(p);
            }
        }
        return normalized;
    }

    private static String normalizePattern(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String stripMinecraftNamespace(String id) {
        return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
    }
}
