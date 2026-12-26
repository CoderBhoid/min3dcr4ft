package dev.mine3d.spatial;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class SpatialMemoryStore {
    static final Comparator<CellKey> CELL_KEY_ORDER =
        Comparator.comparing((CellKey k) -> k.dimension().value())
            .thenComparingInt(CellKey::cx)
            .thenComparingInt(CellKey::cy)
            .thenComparingInt(CellKey::cz);

    private static final long INNER_RADIUS_SQ = 25L;
    private static final long MID_RADIUS_SQ = 400L;

    private final ConcurrentHashMap<CellKey, SpatialCell> cells = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<CellKey, ActiveBuildMask> buildMasks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PlannedSiteMask> siteMasks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Landmark> landmarks = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Consumer<SalienceAlert>> listeners = new CopyOnWriteArrayList<>();

    public List<SalienceAlert> observe(SpatialCell incoming) {
        Objects.requireNonNull(incoming, "incoming");
        AtomicReference<List<SalienceAlert>> emitted = new AtomicReference<>(List.of());
        cells.compute(incoming.key(), (key, previous) -> {
            List<SalienceAlert> alerts = new ArrayList<>();
            ActiveBuildMask buildMask = buildMasks.get(key);
            alerts.addAll(WriteGateDiff.diff(previous, incoming, buildMask, null, incoming.lastObservedTick()));
            if (previous != null) {
                List<PlannedSiteMask> matchingSites = relevantSiteMasks(key);
                if (!matchingSites.isEmpty()) {
                    alerts.addAll(WriteGateDiff.diffSites(previous, incoming, matchingSites, incoming.lastObservedTick()));
                }
            }
            emitted.set(List.copyOf(alerts));
            return incoming;
        });

        List<SalienceAlert> result = emitted.get();
        if (!result.isEmpty()) {
            for (Consumer<SalienceAlert> listener : listeners) {
                for (SalienceAlert alert : result) {
                    listener.accept(alert);
                }
            }
        }
        return result;
    }

    public Optional<SpatialCell> getCell(CellKey key) {
        Objects.requireNonNull(key, "key");
        return Optional.ofNullable(cells.get(key));
    }

    public int cellCount() {
        return cells.size();
    }

    public void addAlertListener(Consumer<SalienceAlert> listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void removeAlertListener(Consumer<SalienceAlert> listener) {
        Objects.requireNonNull(listener, "listener");
        listeners.remove(listener);
    }

    public void registerBuildMask(CellKey key, ActiveBuildMask mask) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(mask, "mask");
        buildMasks.put(key, mask);
    }

    public void unregisterBuildMask(CellKey key) {
        Objects.requireNonNull(key, "key");
        buildMasks.remove(key);
    }

    public void registerSiteMask(PlannedSiteMask mask) {
        Objects.requireNonNull(mask, "mask");
        siteMasks.put(mask.siteId(), mask);
    }

    public void unregisterSiteMask(String siteId) {
        Objects.requireNonNull(siteId, "siteId");
        siteMasks.remove(siteId);
    }

    public void tagLandmark(Landmark landmark) {
        Objects.requireNonNull(landmark, "landmark");
        landmarks.put(landmark.name(), landmark);
    }

    public Optional<Landmark> getLandmark(String name) {
        Objects.requireNonNull(name, "name");
        return Optional.ofNullable(landmarks.get(name));
    }

    public void removeLandmark(String name) {
        Objects.requireNonNull(name, "name");
        landmarks.remove(name);
    }

    public List<Landmark> listLandmarks() {
        List<Landmark> list = new ArrayList<>(landmarks.values());
        list.sort(Comparator.comparing(Landmark::name));
        return List.copyOf(list);
    }

    public List<SpatialCell> queryArea(
        DimensionId dimension,
        BlockPos3i center,
        int radiusBlocks,
        FeatureTag optionalFilter
    ) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(center, "center");
        if (radiusBlocks < 0) {
            throw new IllegalArgumentException("radiusBlocks must be >= 0");
        }
        long radiusSq = (long) radiusBlocks * radiusBlocks;
        List<SpatialCell> matches = new ArrayList<>();
        for (SpatialCell cell : cells.values()) {
            if (!cell.key().dimension().equals(dimension)) {
                continue;
            }
            if (optionalFilter != null && !cell.features().contains(optionalFilter)) {
                continue;
            }
            if (sectionDistanceSquared(cell.key(), center) <= radiusSq) {
                matches.add(cell);
            }
        }
        matches.sort(Comparator.comparing(SpatialCell::key, CELL_KEY_ORDER));
        return List.copyOf(matches);
    }

    public Optional<BlockPos3i> findFlatSite(
        DimensionId dimension,
        int width,
        int depth,
        int maxSlope
    ) {
        Objects.requireNonNull(dimension, "dimension");
        if (width <= 0 || depth <= 0 || maxSlope < 0) {
            throw new IllegalArgumentException("Invalid flat site parameters");
        }
        Map<Long, Integer> globalTop = new HashMap<>();
        for (SpatialCell cell : cells.values()) {
            if (!cell.key().dimension().equals(dimension)) {
                continue;
            }
            int baseX = cell.key().cx() * SpatialCell.SECTION_SIZE;
            int baseZ = cell.key().cz() * SpatialCell.SECTION_SIZE;
            for (int lz = 0; lz < SpatialCell.SECTION_SIZE; lz++) {
                for (int lx = 0; lx < SpatialCell.SECTION_SIZE; lx++) {
                    int topY = cell.topYAt(lx, lz);
                    if (topY != SpatialCell.EMPTY_TOP_Y) {
                        globalTop.merge(packXZ(baseX + lx, baseZ + lz), topY, Math::max);
                    }
                }
            }
        }
        if (globalTop.isEmpty()) {
            return Optional.empty();
        }
        List<Long> origins = new ArrayList<>(globalTop.keySet());
        origins.sort(Comparator.comparingInt(SpatialMemoryStore::unpackX)
            .thenComparingInt(SpatialMemoryStore::unpackZ));
        for (long packed : origins) {
            int ox = unpackX(packed);
            int oz = unpackZ(packed);
            int minY = Integer.MAX_VALUE;
            int maxY = Integer.MIN_VALUE;
            boolean valid = true;
            for (int dx = 0; dx < width && valid; dx++) {
                for (int dz = 0; dz < depth; dz++) {
                    Integer h = globalTop.get(packXZ(ox + dx, oz + dz));
                    if (h == null) {
                        valid = false;
                        break;
                    }
                    if (h < minY) {
                        minY = h;
                    }
                    if (h > maxY) {
                        maxY = h;
                    }
                    if (maxY - minY > maxSlope) {
                        valid = false;
                        break;
                    }
                }
            }
            if (valid) {
                return Optional.of(new BlockPos3i(ox, globalTop.get(packed), oz));
            }
        }
        return Optional.empty();
    }

    public EgoView buildEgoView(
        BlockPos3i agentPos,
        Facing facing,
        DimensionId dimension,
        InnerShell inner,
        List<EntitySighting> nearbyEntities,
        long currentTick
    ) {
        Objects.requireNonNull(agentPos, "agentPos");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(dimension, "dimension");

        InnerShell safeInner = inner == null ? InnerShell.empty() : inner;
        List<EntitySighting> safeNearby = nearbyEntities == null ? List.of() : nearbyEntities;

        List<EgoView.EgoInnerEntry> innerEntries = safeInner.cells().stream()
            .filter(cell -> agentPos.distanceSquared(cell.pos()) <= INNER_RADIUS_SQ)
            .sorted(Comparator.comparing(InnerShell.InnerCell::pos, WriteGateDiff.POS_ORDER))
            .map(cell -> new EgoView.EgoInnerEntry(
                facing.toRelative(agentPos, cell.pos()),
                cell.pos(),
                cell.blockId(),
                cell.walkable(),
                cell.solidFooting(),
                cell.dropDepth(),
                cell.headroom(),
                cell.fluid(),
                cell.hazard(),
                cell.interactable()
            ))
            .toList();

        List<EgoView.EgoMidVoxel> midVoxels = new ArrayList<>();
        List<EgoView.EgoInteractable> midInteractables = new ArrayList<>();
        List<EgoView.EgoHazard> midHazards = new ArrayList<>();
        Map<String, EntitySighting> mergedEntities = new HashMap<>();

        for (SpatialCell cell : cells.values()) {
            if (!cell.key().dimension().equals(dimension)) {
                continue;
            }
            for (EntitySighting sighting : cell.entities().values()) {
                mergeSighting(mergedEntities, sighting, currentTick);
            }
            if (sectionDistanceSquared(cell.key(), agentPos) > MID_RADIUS_SQ) {
                continue;
            }
            int baseX = cell.key().cx() * SpatialCell.SECTION_SIZE;
            int baseZ = cell.key().cz() * SpatialCell.SECTION_SIZE;
            for (SurfaceColumn column : cell.surfaceColumns()) {
                int wx = baseX + column.localX();
                int wz = baseZ + column.localZ();
                for (ExposedVoxel voxel : column.voxels()) {
                    BlockPos3i pos = new BlockPos3i(wx, voxel.y(), wz);
                    long distSq = agentPos.distanceSquared(pos);
                    if (distSq > INNER_RADIUS_SQ && distSq <= MID_RADIUS_SQ) {
                        midVoxels.add(new EgoView.EgoMidVoxel(
                            facing.toRelative(agentPos, pos),
                            pos,
                            voxel.blockId(),
                            voxel.walkable(),
                            voxel.fluid(),
                            voxel.hazardous()
                        ));
                    }
                }
            }
            for (InteractableRecord rec : cell.interactables().values()) {
                long distSq = agentPos.distanceSquared(rec.pos());
                if (distSq > INNER_RADIUS_SQ && distSq <= MID_RADIUS_SQ) {
                    midInteractables.add(new EgoView.EgoInteractable(
                        facing.toRelative(agentPos, rec.pos()),
                        rec.pos(),
                        rec.kind(),
                        rec.blockId(),
                        rec.containerSummary(),
                        rec.observedTick()
                    ));
                }
            }
            for (HazardMarker hazard : cell.hazards().values()) {
                long distSq = agentPos.distanceSquared(hazard.pos());
                if (distSq > INNER_RADIUS_SQ && distSq <= MID_RADIUS_SQ) {
                    midHazards.add(new EgoView.EgoHazard(
                        facing.toRelative(agentPos, hazard.pos()),
                        hazard.pos(),
                        hazard.kind(),
                        hazard.severity(),
                        hazard.observedTick()
                    ));
                }
            }
        }

        midVoxels.sort(Comparator.comparing(EgoView.EgoMidVoxel::pos, WriteGateDiff.POS_ORDER));
        midInteractables.sort(Comparator.comparing(EgoView.EgoInteractable::pos, WriteGateDiff.POS_ORDER));
        midHazards.sort(Comparator.comparing(EgoView.EgoHazard::pos, WriteGateDiff.POS_ORDER));

        for (EntitySighting sighting : safeNearby) {
            mergeSighting(mergedEntities, sighting, currentTick);
        }

        List<EgoView.EgoLandmark> egoLandmarks = landmarks.values().stream()
            .filter(landmark -> landmark.dimension().equals(dimension))
            .sorted(Comparator.comparingLong((Landmark l) -> agentPos.distanceSquared(l.pos()))
                .thenComparing(Landmark::name))
            .map(l -> new EgoView.EgoLandmark(l.name(), facing.toRelative(agentPos, l.pos()), l.pos(), l.notes()))
            .toList();

        List<EgoView.EgoEntity> egoEntities = mergedEntities.values().stream()
            .sorted(Comparator.comparingLong((EntitySighting s) -> agentPos.distanceSquared(s.lastPos()))
                .thenComparing(EntitySighting::entityId))
            .map(s -> new EgoView.EgoEntity(
                s.entityId(),
                s.type(),
                facing.toRelative(agentPos, s.lastPos()),
                s.lastPos(),
                s.lastSeenTick(),
                s.ttlTicks()
            ))
            .toList();

        return new EgoView(
            agentPos,
            facing,
            dimension,
            currentTick,
            innerEntries,
            midVoxels,
            midInteractables,
            midHazards,
            egoLandmarks,
            egoEntities
        );
    }

    public SpatialWorldSnapshot snapshot() {
        List<SpatialCell> snapshotCells = new ArrayList<>(cells.values());
        snapshotCells.sort(Comparator.comparing(SpatialCell::key, CELL_KEY_ORDER));
        return new SpatialWorldSnapshot(snapshotCells, listLandmarks());
    }

    public void loadFrom(SpatialWorldSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        cells.clear();
        landmarks.clear();
        for (SpatialCell cell : snapshot.cells()) {
            cells.put(cell.key(), cell);
        }
        for (Landmark landmark : snapshot.landmarks()) {
            landmarks.put(landmark.name(), landmark);
        }
    }

    private List<PlannedSiteMask> relevantSiteMasks(CellKey key) {
        List<PlannedSiteMask> relevant = new ArrayList<>();
        for (PlannedSiteMask mask : siteMasks.values()) {
            for (BlockPos3i pos : mask.positions()) {
                if (CellKey.fromBlockPos(key.dimension(), pos).equals(key)) {
                    relevant.add(mask);
                    break;
                }
            }
        }
        return relevant;
    }

    private static void mergeSighting(
        Map<String, EntitySighting> target,
        EntitySighting candidate,
        long currentTick
    ) {
        if (candidate == null || candidate.isExpired(currentTick)) {
            return;
        }
        target.merge(candidate.entityId(), candidate, (existing, incoming) ->
            incoming.lastSeenTick() >= existing.lastSeenTick() ? incoming : existing
        );
    }

    private static long sectionDistanceSquared(CellKey key, BlockPos3i center) {
        long minX = (long) key.cx() * SpatialCell.SECTION_SIZE;
        long maxX = minX + SpatialCell.SECTION_SIZE - 1;
        long minY = (long) key.cy() * SpatialCell.SECTION_SIZE;
        long maxY = minY + SpatialCell.SECTION_SIZE - 1;
        long minZ = (long) key.cz() * SpatialCell.SECTION_SIZE;
        long maxZ = minZ + SpatialCell.SECTION_SIZE - 1;

        long dx = axisGap(center.x(), minX, maxX);
        long dy = axisGap(center.y(), minY, maxY);
        long dz = axisGap(center.z(), minZ, maxZ);
        return dx * dx + dy * dy + dz * dz;
    }

    private static long axisGap(long value, long min, long max) {
        if (value < min) {
            return min - value;
        }
        if (value > max) {
            return value - max;
        }
        return 0L;
    }

    private static long packXZ(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private static int unpackX(long packed) {
        return (int) (packed >> 32);
    }

    private static int unpackZ(long packed) {
        return (int) packed;
    }
}
