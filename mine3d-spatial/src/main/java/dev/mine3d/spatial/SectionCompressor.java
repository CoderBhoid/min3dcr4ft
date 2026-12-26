package dev.mine3d.spatial;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class SectionCompressor {
    private static final int SIZE = SpatialCell.SECTION_SIZE;
    private static final int VOLUME = SIZE * SIZE * SIZE;
    private static final int LAVA_POOL_THRESHOLD = 3;
    private static final int WATER_BODY_THRESHOLD = 10;
    private static final int FLAT_CLEARING_MIN_COLUMNS = 200;
    private static final int FLAT_CLEARING_MAX_SLOPE = 1;

    private static final FeatureTag TAG_LAVA_POOL = new FeatureTag("lava_pool");
    private static final FeatureTag TAG_WATER_BODY = new FeatureTag("water_body");
    private static final FeatureTag TAG_FLAT_CLEARING = new FeatureTag("flat_clearing");

    private SectionCompressor() {
    }

    public static SpatialCell compress(CellKey key, VoxelReader reader, long tick, String agentId) {
        return compress(key, reader, null, Set.of(), Map.of(), Map.of(), Map.of(), tick, agentId);
    }

    public static SpatialCell compress(
        CellKey key,
        VoxelReader reader,
        VoxelReader neighborReader,
        Set<FeatureTag> callerTags,
        Map<BlockPos3i, InteractableRecord> interactables,
        Map<BlockPos3i, HazardMarker> hazards,
        Map<String, EntitySighting> entities,
        long tick,
        String agentId
    ) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(reader, "reader");
        Objects.requireNonNull(agentId, "agentId");

        Set<FeatureTag> baseTags = callerTags == null ? Set.of() : callerTags;
        Map<BlockPos3i, InteractableRecord> safeInteractables = interactables == null ? Map.of() : Map.copyOf(interactables);
        Map<BlockPos3i, HazardMarker> safeHazards = hazards == null ? Map.of() : Map.copyOf(hazards);
        Map<String, EntitySighting> safeEntities = entities == null ? Map.of() : Map.copyOf(entities);

        SectionBlock[] blocks = new SectionBlock[VOLUME];
        int[] sectionTopY = new int[SpatialCell.HEIGHTMAP_LENGTH];
        Arrays.fill(sectionTopY, SpatialCell.EMPTY_TOP_Y);

        int baseX = key.cx() * SIZE;
        int baseY = key.cy() * SIZE;
        int baseZ = key.cz() * SIZE;
        int lavaCount = 0;
        int waterCount = 0;

        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                int colIdx = z * SIZE + x;
                for (int y = 0; y < SIZE; y++) {
                    SectionBlock block = reader.at(x, y, z);
                    blocks[index(x, y, z)] = block;
                    if (block == null) {
                        continue;
                    }
                    if (block.solid()) {
                        int worldY = baseY + y;
                        if (worldY > sectionTopY[colIdx]) {
                            sectionTopY[colIdx] = worldY;
                        }
                    }
                    String lowerId = block.blockId().toLowerCase(Locale.ROOT);
                    if (lowerId.contains("lava")) {
                        lavaCount++;
                    } else if (lowerId.contains("water")) {
                        waterCount++;
                    }
                }
            }
        }

        List<SurfaceColumn> columns = new ArrayList<>();
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                List<ExposedVoxel> voxels = new ArrayList<>();
                for (int y = 0; y < SIZE; y++) {
                    SectionBlock block = blocks[index(x, y, z)];
                    if (block == null) {
                        continue;
                    }
                    BlockPos3i worldPos = new BlockPos3i(baseX + x, baseY + y, baseZ + z);
                    boolean isInteractable = safeInteractables.containsKey(worldPos);
                    boolean isHazard = block.hazardous() || safeHazards.containsKey(worldPos);
                    if (!block.solid() && !block.fluid() && !isHazard && !isInteractable) {
                        continue;
                    }
                    boolean keep = block.fluid()
                        || isHazard
                        || isInteractable
                        || !block.opaque()
                        || hasNonOpaqueSolidNeighbor(blocks, neighborReader, x, y, z);
                    if (!keep) {
                        continue;
                    }
                    boolean walkable = block.solid()
                        && !block.fluid()
                        && !isHazard
                        && isPassable(blocks, neighborReader, x, y + 1, z)
                        && isPassable(blocks, neighborReader, x, y + 2, z);
                    voxels.add(new ExposedVoxel(worldPos.y(), block.blockId(), walkable, block.fluid(), isHazard));
                }
                if (!voxels.isEmpty()) {
                    columns.add(new SurfaceColumn(x, z, voxels));
                }
            }
        }

        Set<FeatureTag> features = new LinkedHashSet<>(baseTags);
        if (lavaCount >= LAVA_POOL_THRESHOLD) {
            features.add(TAG_LAVA_POOL);
        }
        if (waterCount >= WATER_BODY_THRESHOLD) {
            features.add(TAG_WATER_BODY);
        }
        if (isFlatClearing(sectionTopY)) {
            features.add(TAG_FLAT_CLEARING);
        }

        return new SpatialCell(
            key,
            sectionTopY,
            columns,
            features,
            safeInteractables,
            safeHazards,
            safeEntities,
            tick,
            agentId
        );
    }

    private static int index(int x, int y, int z) {
        return (y << 8) | (z << 4) | x;
    }

    private static SectionBlock lookup(SectionBlock[] blocks, VoxelReader neighborReader, int x, int y, int z) {
        if (x >= 0 && x < SIZE && y >= 0 && y < SIZE && z >= 0 && z < SIZE) {
            return blocks[index(x, y, z)];
        }
        return neighborReader == null ? null : neighborReader.at(x, y, z);
    }

    private static boolean hasNonOpaqueSolidNeighbor(
        SectionBlock[] blocks,
        VoxelReader neighborReader,
        int x,
        int y,
        int z
    ) {
        return !isOpaqueSolid(lookup(blocks, neighborReader, x - 1, y, z))
            || !isOpaqueSolid(lookup(blocks, neighborReader, x + 1, y, z))
            || !isOpaqueSolid(lookup(blocks, neighborReader, x, y - 1, z))
            || !isOpaqueSolid(lookup(blocks, neighborReader, x, y + 1, z))
            || !isOpaqueSolid(lookup(blocks, neighborReader, x, y, z - 1))
            || !isOpaqueSolid(lookup(blocks, neighborReader, x, y, z + 1));
    }

    private static boolean isOpaqueSolid(SectionBlock block) {
        return block != null && block.solid() && block.opaque();
    }

    private static boolean isPassable(SectionBlock[] blocks, VoxelReader neighborReader, int x, int y, int z) {
        SectionBlock block = lookup(blocks, neighborReader, x, y, z);
        return block == null || (!block.solid() && !block.fluid());
    }

    private static boolean isFlatClearing(int[] sectionTopY) {
        int nonEmpty = 0;
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int height : sectionTopY) {
            if (height == SpatialCell.EMPTY_TOP_Y) {
                continue;
            }
            nonEmpty++;
            if (height < min) {
                min = height;
            }
            if (height > max) {
                max = height;
            }
        }
        return nonEmpty >= FLAT_CLEARING_MIN_COLUMNS && (max - min) <= FLAT_CLEARING_MAX_SLOPE;
    }
}
