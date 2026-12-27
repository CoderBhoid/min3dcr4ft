package dev.mine3d.adapter;

import dev.mine3d.bridge.mcp.SseEventHub;
import dev.mine3d.bridge.runtime.InventorySlot;
import dev.mine3d.bridge.runtime.PlayerStatusSnapshot;
import dev.mine3d.bridge.spi.AddonRegistry;
import dev.mine3d.bridge.spi.Mine3DMemoryListener;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.EntitySighting;
import dev.mine3d.spatial.EphemeralEventBuffer;
import dev.mine3d.spatial.Facing;
import dev.mine3d.spatial.FeatureTag;
import dev.mine3d.spatial.HazardKind;
import dev.mine3d.spatial.HazardMarker;
import dev.mine3d.spatial.InnerShell;
import dev.mine3d.spatial.InteractableKind;
import dev.mine3d.spatial.InteractableRecord;
import dev.mine3d.spatial.Landmark;
import dev.mine3d.spatial.SalienceAlert;
import dev.mine3d.spatial.SectionBlock;
import dev.mine3d.spatial.SectionCompressor;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SpatialMemoryStore;
import dev.mine3d.spatial.WorldEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class SpatialCapturePipeline {
    private static final Logger LOGGER = LoggerFactory.getLogger(Mine3DMod.MOD_ID + "-spatial");
    private static final String AGENT_ID = "mine3d-client";
    private static final String AIR_ID = "minecraft:air";
    private static final int QUEUE_CAPACITY = 64;
    private static final int INNER_RADIUS = 5;
    private static final int INNER_RADIUS_SQ = INNER_RADIUS * INNER_RADIUS;
    private static final int MID_RADIUS = 20;
    private static final int MID_RADIUS_SQ = MID_RADIUS * MID_RADIUS;
    private static final int DIRTY_RADIUS = 64;
    private static final int DIRTY_RADIUS_SQ = DIRTY_RADIUS * DIRTY_RADIUS;
    private static final int ENTITY_RADIUS_SQ = 32 * 32;
    private static final long ENTITY_TTL_TICKS = 200L;
    private static final int MAX_DROP_DEPTH = 8;
    private static final int MAX_HEADROOM = 3;
    private static final int SECTION_SIZE = SpatialCell.SECTION_SIZE;
    private static final int SECTION_VOLUME = SECTION_SIZE * SECTION_SIZE * SECTION_SIZE;
    private static final long DIRTY_BURST_BUDGET_NANOS = 2_000_000L;

    private final SpatialMemoryStore store;
    private final EphemeralEventBuffer eventBuffer;
    private final SseEventHub sseHub;
    private final AddonRegistry addonRegistry;
    private final Mine3DConfig config;
    private final BlockClassifier classifier = new BlockClassifier();

    private final ArrayBlockingQueue<WorkerTask> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final ConcurrentLinkedQueue<CellKey> dirtySections = new ConcurrentLinkedQueue<>();
    private final Set<CellKey> dirtySectionSet = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<CellKey, Set<FeatureTag>> persistentCellTags = new ConcurrentHashMap<>();
    private final AtomicReference<EgoView> latestEgoView = new AtomicReference<>();
    private final AtomicReference<PlayerStatusSnapshot> latestStatus = new AtomicReference<>();
    private final AtomicBoolean running = new AtomicBoolean(false);

    private final List<int[]> sectionOffsets = buildSectionOffsets();
    private final BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos probePos = new BlockPos.MutableBlockPos();
    private int scanCursor;
    private Thread workerThread;

    public SpatialCapturePipeline(
        SpatialMemoryStore store,
        EphemeralEventBuffer eventBuffer,
        SseEventHub sseHub,
        AddonRegistry addonRegistry,
        Mine3DConfig config
    ) {
        this.store = Objects.requireNonNull(store, "store");
        this.eventBuffer = Objects.requireNonNull(eventBuffer, "eventBuffer");
        this.sseHub = Objects.requireNonNull(sseHub, "sseHub");
        this.addonRegistry = Objects.requireNonNull(addonRegistry, "addonRegistry");
        this.config = Objects.requireNonNull(config, "config");
    }

    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        workerThread = new Thread(this::workerLoop, "mine3d-spatial-worker");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        queue.clear();
        if (workerThread != null) {
            workerThread.interrupt();
            try {
                workerThread.join(2_000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            workerThread = null;
        }
    }

    public Optional<EgoView> latestEgoView() {
        return Optional.ofNullable(latestEgoView.get());
    }

    public Optional<PlayerStatusSnapshot> latestStatus() {
        return Optional.ofNullable(latestStatus.get());
    }

    public void resetForWorld() {
        queue.clear();
        dirtySections.clear();
        dirtySectionSet.clear();
        persistentCellTags.clear();
        latestEgoView.set(null);
        latestStatus.set(null);
        scanCursor = 0;
    }

    public void markSectionsDirty(Collection<CellKey> keys) {
        Objects.requireNonNull(keys, "keys");
        for (CellKey key : keys) {
            if (key != null && dirtySectionSet.add(key)) {
                dirtySections.offer(key);
            }
        }
    }

    public void applyBuildTag(
        DimensionId dimension,
        String blueprintId,
        BlockPos3i anchor,
        Set<CellKey> affectedCells,
        boolean isUndo
    ) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(blueprintId, "blueprintId");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(affectedCells, "affectedCells");

        FeatureTag tag = new FeatureTag("player_build:" + blueprintId);
        if (isUndo) {
            store.removeLandmark(tag.value());
            for (CellKey key : affectedCells) {
                persistentCellTags.computeIfPresent(key, (k, existing) -> {
                    existing.remove(tag);
                    return existing.isEmpty() ? null : existing;
                });
            }
        } else {
            store.tagLandmark(new Landmark(tag.value(), dimension, anchor, "creative build"));
            for (CellKey key : affectedCells) {
                persistentCellTags.compute(key, (k, existing) -> {
                    Set<FeatureTag> tags = existing == null ? ConcurrentHashMap.newKeySet() : existing;
                    tags.add(tag);
                    return tags;
                });
            }
        }
        markSectionsDirty(affectedCells);
    }

    public void drainAndReset(long timeoutMs) {
        if (running.get() && timeoutMs > 0L) {
            CountDownLatch latch = new CountDownLatch(1);
            FlushTask flush = new FlushTask(latch);
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            try {
                while (running.get()) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0L) {
                        LOGGER.warn("Timed out queuing spatial flush sentinel");
                        break;
                    }
                    if (queue.offer(flush, Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(50L)), TimeUnit.NANOSECONDS)) {
                        long waitNanos = deadline - System.nanoTime();
                        if (waitNanos > 0L && !latch.await(waitNanos, TimeUnit.NANOSECONDS)) {
                            LOGGER.warn("Timed out draining spatial worker queue");
                        }
                        break;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        resetForWorld();
    }

    public void updateContainerSummary(
        DimensionId dimension,
        BlockPos3i pos,
        InteractableKind kind,
        String blockId,
        Map<String, Integer> summary,
        long tick
    ) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(blockId, "blockId");
        Objects.requireNonNull(summary, "summary");
        enqueueDropOldest(new ContainerUpdateTask(dimension, pos, kind, blockId, Map.copyOf(summary), tick));
    }

    public void tick(Minecraft mc, long tick, String worldId) {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) {
            return;
        }
        long deadline = System.nanoTime() + config.scanBudgetNanos();

        DimensionId dimension = new DimensionId(level.dimension().identifier().toString());
        BlockPos3i agentPos = BlockClassifier.toBlockPos3i(player.blockPosition());
        Facing facing = BlockClassifier.facingFromDirection(player.getDirection());

        PlayerStatusSnapshot status = capturePlayerStatus(mc, player, dimension, agentPos, facing, tick, worldId);
        latestStatus.set(status);

        List<EntitySighting> nearbyEntities = captureEntities(level, player, agentPos, tick);
        InnerShell innerShell = captureInnerShell(level, agentPos);

        latestEgoView.set(store.buildEgoView(agentPos, facing, dimension, innerShell, nearbyEntities, tick));

        boolean allowBackgroundFloor = dirtySections.isEmpty() && tick % 10L == 0L;
        if (System.nanoTime() >= deadline && dirtySections.isEmpty() && !allowBackgroundFloor) {
            return;
        }
        long scanDeadline = allowBackgroundFloor
            ? Math.max(deadline, System.nanoTime() + DIRTY_BURST_BUDGET_NANOS)
            : deadline;
        scanMidShellSections(level, dimension, agentPos, nearbyEntities, tick, scanDeadline);
    }

    private PlayerStatusSnapshot capturePlayerStatus(
        Minecraft mc,
        LocalPlayer player,
        DimensionId dimension,
        BlockPos3i agentPos,
        Facing facing,
        long tick,
        String worldId
    ) {
        Inventory inv = player.getInventory();
        int size = inv.getContainerSize();
        List<InventorySlot> slots = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty()) {
                slots.add(new InventorySlot(i, classifier.itemId(stack.getItem()), stack.getCount()));
            }
        }
        GameType mode = mc.gameMode != null ? mc.gameMode.getPlayerMode() : null;
        String gameModeName = mode != null ? mode.getName() : "unknown";
        return new PlayerStatusSnapshot(
            dimension,
            agentPos,
            player.getYRot(),
            player.getXRot(),
            facing,
            player.getHealth(),
            player.getMaxHealth(),
            player.getFoodData().getFoodLevel(),
            player.getFoodData().getSaturationLevel(),
            player.getAirSupply(),
            player.getMaxAirSupply(),
            player.isUnderWater(),
            gameModeName,
            inv.getSelectedSlot(),
            slots,
            tick,
            worldId
        );
    }

    private List<EntitySighting> captureEntities(
        ClientLevel level,
        LocalPlayer self,
        BlockPos3i agentPos,
        long tick
    ) {
        List<EntitySighting> sightings = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == null || entity == self) {
                continue;
            }
            BlockPos3i pos = BlockClassifier.toBlockPos3i(entity.blockPosition());
            if (agentPos.distanceSquared(pos) > ENTITY_RADIUS_SQ) {
                continue;
            }
            sightings.add(new EntitySighting(
                entity.getStringUUID(),
                classifier.entityTypeId(entity.getType()),
                pos,
                tick,
                ENTITY_TTL_TICKS
            ));
        }
        return sightings;
    }

    private InnerShell captureInnerShell(ClientLevel level, BlockPos3i agentPos) {
        List<InnerShell.InnerCell> cells = new ArrayList<>();
        int ox = agentPos.x();
        int oy = agentPos.y();
        int oz = agentPos.z();
        for (int dy = -INNER_RADIUS; dy <= INNER_RADIUS; dy++) {
            int y = oy + dy;
            if (level.isOutsideBuildHeight(y)) {
                continue;
            }
            for (int dx = -INNER_RADIUS; dx <= INNER_RADIUS; dx++) {
                int dx2 = dx * dx + dy * dy;
                if (dx2 > INNER_RADIUS_SQ) {
                    continue;
                }
                int x = ox + dx;
                for (int dz = -INNER_RADIUS; dz <= INNER_RADIUS; dz++) {
                    if (dx2 + dz * dz > INNER_RADIUS_SQ) {
                        continue;
                    }
                    int z = oz + dz;
                    mutablePos.set(x, y, z);
                    BlockState state = level.getBlockState(mutablePos);
                    FluidState fluid = state.getFluidState();
                    HazardKind hazard = BlockClassifier.hazardKind(state, fluid);
                    InteractableKind interactable = BlockClassifier.interactableKind(state);
                    boolean isFluid = !fluid.isEmpty();

                    if (state.isAir() && !isFluid && hazard == null && interactable == null) {
                        if (dy == 0) {
                            boolean footing = isSolidAt(level, x, y - 1, z);
                            if (!footing) {
                                int drop = computeDropDepth(level, x, y - 1, z);
                                int headroom = computeHeadroom(level, x, y, z);
                                cells.add(new InnerShell.InnerCell(
                                    new BlockPos3i(x, y, z),
                                    AIR_ID,
                                    false,
                                    false,
                                    drop,
                                    headroom,
                                    false,
                                    drop >= 4 ? HazardKind.DEEP_DROP : null,
                                    null
                                ));
                            }
                        }
                        continue;
                    }

                    boolean solid = BlockClassifier.isSolid(state, level, mutablePos);
                    boolean solidFooting = solid || isSolidAt(level, x, y - 1, z);
                    int dropDepth = solidFooting ? 0 : computeDropDepth(level, x, y - 1, z);
                    int headroom = computeHeadroom(level, x, y + 1, z);
                    boolean walkable = solid && !isFluid && hazard == null && headroom >= 2;
                    cells.add(new InnerShell.InnerCell(
                        new BlockPos3i(x, y, z),
                        classifier.blockId(state),
                        walkable,
                        solidFooting,
                        dropDepth,
                        headroom,
                        isFluid,
                        hazard,
                        interactable
                    ));
                }
            }
        }
        return new InnerShell(cells);
    }

    private void scanMidShellSections(
        ClientLevel level,
        DimensionId dimension,
        BlockPos3i agentPos,
        List<EntitySighting> nearbyEntities,
        long tick,
        long deadline
    ) {
        ClientChunkCache chunkSource = level.getChunkSource();
        int playerSx = agentPos.chunkX();
        int playerSy = agentPos.chunkY();
        int playerSz = agentPos.chunkZ();
        int maxSections = config.maxSectionsPerTick();
        int scanned = 0;
        int offsetCount = sectionOffsets.size();

        Map<CellKey, Map<String, EntitySighting>> entitiesByCell = null;

        boolean firstDirtyAttempt = true;
        while (scanned < maxSections && (firstDirtyAttempt || System.nanoTime() < deadline)) {
            CellKey key = dirtySections.poll();
            if (key == null) {
                break;
            }
            dirtySectionSet.remove(key);
            if (!key.dimension().equals(dimension) || !overlapsRadius(key, agentPos, DIRTY_RADIUS_SQ)) {
                continue;
            }
            int sectionIndex = level.getSectionIndexFromSectionY(key.cy());
            if (sectionIndex < 0) {
                continue;
            }
            LevelChunk chunk = chunkSource.getChunk(key.cx(), key.cz(), ChunkStatus.FULL, false);
            if (chunk == null) {
                continue;
            }
            LevelChunkSection[] sections = chunk.getSections();
            if (sectionIndex >= sections.length) {
                continue;
            }
            LevelChunkSection section = sections[sectionIndex];
            if (section == null) {
                continue;
            }
            if (entitiesByCell == null) {
                entitiesByCell = groupEntitiesByCell(dimension, nearbyEntities);
            }
            long sectionDeadline = firstDirtyAttempt
                ? Math.max(deadline, System.nanoTime() + DIRTY_BURST_BUDGET_NANOS)
                : deadline;
            firstDirtyAttempt = false;
            SectionCaptureTask task;
            if (section.hasOnlyAir()) {
                task = new SectionCaptureTask(
                    key,
                    new SectionBlock[SECTION_VOLUME],
                    Map.of(),
                    Map.of(),
                    entitiesByCell.getOrDefault(key, Map.of()),
                    tick
                );
            } else {
                task = snapshotSection(
                    level,
                    section,
                    key,
                    entitiesByCell.getOrDefault(key, Map.of()),
                    tick,
                    sectionDeadline
                );
            }
            if (task == null) {
                if (dirtySectionSet.add(key)) {
                    dirtySections.offer(key);
                }
                return;
            }
            enqueueDropOldest(task);
            scanned++;
        }

        for (int attempt = 0; attempt < offsetCount && scanned < maxSections; attempt++) {
            if (System.nanoTime() >= deadline) {
                break;
            }
            int[] offset = sectionOffsets.get(scanCursor);
            scanCursor = (scanCursor + 1) % offsetCount;

            int sx = playerSx + offset[0];
            int sy = playerSy + offset[1];
            int sz = playerSz + offset[2];

            CellKey key = new CellKey(dimension, sx, sy, sz);
            if (!overlapsMidShell(key, agentPos)) {
                continue;
            }
            int sectionIndex = level.getSectionIndexFromSectionY(sy);
            if (sectionIndex < 0) {
                continue;
            }
            LevelChunk chunk = chunkSource.getChunk(sx, sz, ChunkStatus.FULL, false);
            if (chunk == null) {
                continue;
            }
            LevelChunkSection[] sections = chunk.getSections();
            if (sectionIndex >= sections.length) {
                continue;
            }
            LevelChunkSection section = sections[sectionIndex];
            if (section == null || section.hasOnlyAir()) {
                continue;
            }
            if (entitiesByCell == null) {
                entitiesByCell = groupEntitiesByCell(dimension, nearbyEntities);
            }
            SectionCaptureTask task = snapshotSection(
                level,
                section,
                key,
                entitiesByCell.getOrDefault(key, Map.of()),
                tick,
                deadline
            );
            if (task == null) {
                break;
            }
            enqueueDropOldest(task);
            scanned++;
        }
    }

    private SectionCaptureTask snapshotSection(
        ClientLevel level,
        LevelChunkSection section,
        CellKey key,
        Map<String, EntitySighting> entities,
        long tick,
        long deadline
    ) {
        SectionBlock[] blocks = new SectionBlock[SECTION_VOLUME];
        Map<BlockPos3i, InteractableRecord> interactables = new HashMap<>();
        Map<BlockPos3i, HazardMarker> hazards = new HashMap<>();
        int baseX = key.cx() * SECTION_SIZE;
        int baseY = key.cy() * SECTION_SIZE;
        int baseZ = key.cz() * SECTION_SIZE;

        for (int ly = 0; ly < SECTION_SIZE; ly++) {
            if ((ly & 3) == 0 && ly > 0 && System.nanoTime() >= deadline) {
                return null;
            }
            int wy = baseY + ly;
            int yOffset = ly << 8;
            for (int lz = 0; lz < SECTION_SIZE; lz++) {
                int wz = baseZ + lz;
                int yzOffset = yOffset | (lz << 4);
                for (int lx = 0; lx < SECTION_SIZE; lx++) {
                    BlockState state = section.getBlockState(lx, ly, lz);
                    if (state.isAir()) {
                        continue;
                    }
                    FluidState fluid = section.getFluidState(lx, ly, lz);
                    boolean isFluid = !fluid.isEmpty();
                    boolean opaque = state.canOcclude();
                    boolean solid;
                    if (opaque) {
                        solid = true;
                    } else {
                        mutablePos.set(baseX + lx, wy, wz);
                        solid = !state.getCollisionShape(level, mutablePos).isEmpty();
                    }
                    HazardKind hazard = BlockClassifier.hazardKind(state, fluid);
                    InteractableKind interactable = BlockClassifier.interactableKind(state);
                    String blockId = classifier.blockId(state);

                    blocks[yzOffset | lx] = new SectionBlock(blockId, solid, isFluid, hazard != null, opaque);

                    if (interactable != null) {
                        BlockPos3i worldPos = new BlockPos3i(baseX + lx, wy, wz);
                        interactables.put(worldPos, new InteractableRecord(worldPos, interactable, blockId, Map.of(), tick));
                    }
                    if (hazard != null) {
                        BlockPos3i worldPos = new BlockPos3i(baseX + lx, wy, wz);
                        hazards.put(worldPos, new HazardMarker(worldPos, hazard, BlockClassifier.hazardSeverity(hazard), tick));
                    }
                }
            }
        }
        return new SectionCaptureTask(key, blocks, interactables, hazards, entities, tick);
    }

    private void enqueueDropOldest(WorkerTask task) {
        while (!queue.offer(task)) {
            WorkerTask dropped = queue.poll();
            if (dropped instanceof FlushTask flush) {
                flush.latch().countDown();
            }
        }
    }

    private void workerLoop() {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            WorkerTask task;
            try {
                task = queue.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            try {
                switch (task) {
                    case SectionCaptureTask sectionTask -> handleSectionCapture(sectionTask);
                    case ContainerUpdateTask containerTask -> handleContainerUpdate(containerTask);
                    case FlushTask flushTask -> flushTask.latch().countDown();
                }
            } catch (Throwable t) {
                LOGGER.warn("Spatial worker task failed: {}", t.getMessage());
                if (task instanceof FlushTask flushTask) {
                    flushTask.latch().countDown();
                }
            }
        }
        WorkerTask remaining;
        while ((remaining = queue.poll()) != null) {
            if (remaining instanceof FlushTask flushTask) {
                flushTask.latch().countDown();
            }
        }
    }

    private void handleSectionCapture(SectionCaptureTask task) {
        Map<BlockPos3i, InteractableRecord> mergedInteractables = new HashMap<>(task.interactables());
        Optional<SpatialCell> previousOpt = store.getCell(task.key());
        if (previousOpt.isPresent()) {
            Map<BlockPos3i, InteractableRecord> prevInteractables = previousOpt.get().interactables();
            for (Map.Entry<BlockPos3i, InteractableRecord> entry : mergedInteractables.entrySet()) {
                InteractableRecord prev = prevInteractables.get(entry.getKey());
                InteractableRecord curr = entry.getValue();
                if (prev != null
                    && prev.blockId().equals(curr.blockId())
                    && !prev.containerSummary().isEmpty()
                    && curr.containerSummary().isEmpty()) {
                    entry.setValue(new InteractableRecord(
                        curr.pos(),
                        curr.kind(),
                        curr.blockId(),
                        prev.containerSummary(),
                        prev.observedTick()
                    ));
                }
            }
        }

        Set<FeatureTag> rawTags = persistentCellTags.get(task.key());
        Set<FeatureTag> callerTags = rawTags == null ? Set.of() : Set.copyOf(rawTags);
        SectionBlock[] blocks = task.blocks();
        SpatialCell cell = SectionCompressor.compress(
            task.key(),
            (lx, ly, lz) -> blocks[(ly << 8) | (lz << 4) | lx],
            null,
            callerTags,
            mergedInteractables,
            task.hazards(),
            task.entities(),
            task.tick(),
            AGENT_ID
        );
        publishCell(cell);
    }

    private void handleContainerUpdate(ContainerUpdateTask task) {
        CellKey key = CellKey.fromBlockPos(task.dimension(), task.pos());
        Optional<SpatialCell> previousOpt = store.getCell(key);
        InteractableRecord updatedRecord = new InteractableRecord(
            task.pos(),
            task.kind(),
            task.blockId(),
            task.summary(),
            task.tick()
        );

        SpatialCell updatedCell;
        if (previousOpt.isPresent()) {
            SpatialCell prev = previousOpt.get();
            InteractableRecord existing = prev.interactables().get(task.pos());
            if (existing != null
                && existing.blockId().equals(task.blockId())
                && existing.containerSummary().equals(task.summary())) {
                return;
            }
            Map<BlockPos3i, InteractableRecord> interactables = new HashMap<>(prev.interactables());
            interactables.put(task.pos(), updatedRecord);
            updatedCell = new SpatialCell(
                prev.key(),
                prev.sectionTopYCopy(),
                prev.surfaceColumns(),
                prev.features(),
                interactables,
                prev.hazards(),
                prev.entities(),
                task.tick(),
                AGENT_ID
            );
        } else {
            int[] emptyTopY = new int[SpatialCell.HEIGHTMAP_LENGTH];
            Arrays.fill(emptyTopY, SpatialCell.EMPTY_TOP_Y);
            updatedCell = new SpatialCell(
                key,
                emptyTopY,
                List.of(),
                Set.of(),
                Map.of(task.pos(), updatedRecord),
                Map.of(),
                Map.of(),
                task.tick(),
                AGENT_ID
            );
        }
        publishCell(updatedCell);
    }

    private void publishCell(SpatialCell cell) {
        List<SalienceAlert> alerts = store.observe(cell);
        for (SalienceAlert alert : alerts) {
            WorldEvent.SalienceEvent event = new WorldEvent.SalienceEvent(alert);
            eventBuffer.push(event);
            sseHub.publish(event);
        }
        for (Mine3DMemoryListener listener : addonRegistry.memoryListeners()) {
            try {
                listener.onCellUpdated(cell);
            } catch (RuntimeException e) {
                LOGGER.warn("Memory listener {} failed: {}", listener.id(), e.getMessage());
            }
        }
    }

    private boolean isSolidAt(ClientLevel level, int x, int y, int z) {
        if (level.isOutsideBuildHeight(y)) {
            return false;
        }
        probePos.set(x, y, z);
        return BlockClassifier.isSolid(level.getBlockState(probePos), level, probePos);
    }

    private int computeDropDepth(ClientLevel level, int x, int startY, int z) {
        int depth = 0;
        for (int i = 0; i < MAX_DROP_DEPTH; i++) {
            int y = startY - i;
            if (level.isOutsideBuildHeight(y)) {
                return MAX_DROP_DEPTH;
            }
            probePos.set(x, y, z);
            BlockState state = level.getBlockState(probePos);
            if (BlockClassifier.isSolid(state, level, probePos) || !state.getFluidState().isEmpty()) {
                return depth;
            }
            depth++;
        }
        return depth;
    }

    private int computeHeadroom(ClientLevel level, int x, int startY, int z) {
        int count = 0;
        for (int i = 0; i < MAX_HEADROOM; i++) {
            int y = startY + i;
            if (level.isOutsideBuildHeight(y)) {
                return count;
            }
            probePos.set(x, y, z);
            BlockState state = level.getBlockState(probePos);
            if (!BlockClassifier.isPassable(state, state.getFluidState(), level, probePos)) {
                return count;
            }
            count++;
        }
        return count;
    }

    private static Map<CellKey, Map<String, EntitySighting>> groupEntitiesByCell(
        DimensionId dimension,
        List<EntitySighting> sightings
    ) {
        Map<CellKey, Map<String, EntitySighting>> grouped = new HashMap<>();
        for (EntitySighting sighting : sightings) {
            CellKey cellKey = CellKey.fromBlockPos(dimension, sighting.lastPos());
            grouped.computeIfAbsent(cellKey, k -> new HashMap<>()).put(sighting.entityId(), sighting);
        }
        return grouped;
    }

    private static boolean overlapsMidShell(CellKey key, BlockPos3i center) {
        if (!overlapsRadius(key, center, MID_RADIUS_SQ)) {
            return false;
        }
        int minX = key.cx() * SECTION_SIZE;
        int maxX = minX + SECTION_SIZE - 1;
        int minY = key.cy() * SECTION_SIZE;
        int maxY = minY + SECTION_SIZE - 1;
        int minZ = key.cz() * SECTION_SIZE;
        int maxZ = minZ + SECTION_SIZE - 1;
        long dxMax = Math.max(Math.abs((long) center.x() - minX), Math.abs((long) center.x() - maxX));
        long dyMax = Math.max(Math.abs((long) center.y() - minY), Math.abs((long) center.y() - maxY));
        long dzMax = Math.max(Math.abs((long) center.z() - minZ), Math.abs((long) center.z() - maxZ));
        return (dxMax * dxMax + dyMax * dyMax + dzMax * dzMax) > INNER_RADIUS_SQ;
    }

    private static boolean overlapsRadius(CellKey key, BlockPos3i center, long radiusSq) {
        int minX = key.cx() * SECTION_SIZE;
        int maxX = minX + SECTION_SIZE - 1;
        int minY = key.cy() * SECTION_SIZE;
        int maxY = minY + SECTION_SIZE - 1;
        int minZ = key.cz() * SECTION_SIZE;
        int maxZ = minZ + SECTION_SIZE - 1;

        long dxMin = axisGap(center.x(), minX, maxX);
        long dyMin = axisGap(center.y(), minY, maxY);
        long dzMin = axisGap(center.z(), minZ, maxZ);
        return (dxMin * dxMin + dyMin * dyMin + dzMin * dzMin) <= radiusSq;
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

    private static List<int[]> buildSectionOffsets() {
        List<int[]> offsets = new ArrayList<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    offsets.add(new int[]{dx, dy, dz});
                }
            }
        }
        offsets.sort(Comparator.comparingInt(o -> o[0] * o[0] + o[1] * o[1] + o[2] * o[2]));
        return List.copyOf(offsets);
    }

    private sealed interface WorkerTask permits SectionCaptureTask, ContainerUpdateTask, FlushTask {
    }

    private record SectionCaptureTask(
        CellKey key,
        SectionBlock[] blocks,
        Map<BlockPos3i, InteractableRecord> interactables,
        Map<BlockPos3i, HazardMarker> hazards,
        Map<String, EntitySighting> entities,
        long tick
    ) implements WorkerTask {
    }

    private record ContainerUpdateTask(
        DimensionId dimension,
        BlockPos3i pos,
        InteractableKind kind,
        String blockId,
        Map<String, Integer> summary,
        long tick
    ) implements WorkerTask {
    }

    private record FlushTask(CountDownLatch latch) implements WorkerTask {
    }
}
