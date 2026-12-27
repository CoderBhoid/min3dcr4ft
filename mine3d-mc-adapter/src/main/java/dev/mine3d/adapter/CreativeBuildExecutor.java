package dev.mine3d.adapter;

import com.google.gson.JsonObject;
import dev.mine3d.bridge.runtime.BuildProgressSnapshot;
import dev.mine3d.bridge.spi.ToolResult;
import dev.mine3d.builder.BlockStateSpec;
import dev.mine3d.builder.CreativePlacement;
import dev.mine3d.builder.CreativePlan;
import dev.mine3d.builder.CreativeUndoEntry;
import dev.mine3d.builder.CreativeUndoRecorder;
import dev.mine3d.builder.CreativeUndoStack;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class CreativeBuildExecutor {
    public static final CreativeBuildExecutor INSTANCE = new CreativeBuildExecutor();
    public static final int MAX_BLOCKS_PER_TICK = 1024;
    public static final long TICK_BUDGET_NANOS = 8_000_000L;
    public static final int MAX_UNDO_ENTRIES = 10;
    public static final int PLACEMENT_FLAGS =
        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private static final String MODE_CREATIVE = "creative";
    private static final String MODE_CREATIVE_UNDO = "creative_undo";

    private final CreativeUndoStack undoStack = new CreativeUndoStack(MAX_UNDO_ENTRIES);
    private final AtomicReference<BuildProgressSnapshot> latestProgress =
        new AtomicReference<>(BuildProgressSnapshot.idle());
    private final AtomicReference<BuildCompletionListener> completionListener = new AtomicReference<>();
    private final AtomicLong jobSequence = new AtomicLong();
    private final Object jobLock = new Object();

    private ActiveJob activeJob;

    @FunctionalInterface
    public interface BuildCompletionListener {
        void onBuildCompleted(
            String jobId,
            String blueprintId,
            DimensionId dimension,
            BlockPos3i anchor,
            Set<CellKey> affectedCells,
            boolean isUndo,
            int placedBlocks,
            int totalBlocks,
            int failedBlocks
        );
    }

    private CreativeBuildExecutor() {
    }

    public void setCompletionListener(BuildCompletionListener listener) {
        completionListener.set(listener);
    }

    public BuildProgressSnapshot progress() {
        return latestProgress.get();
    }

    public ToolResult submitPlan(MinecraftServer server, ServerLevel level, CreativePlan plan) {
        if (server == null || level == null) {
            return ToolResult.failure("Server level is unavailable", "CREATIVE_AUTHORITY_UNAVAILABLE");
        }
        Objects.requireNonNull(plan, "plan");

        String jobId = "creative-" + jobSequence.incrementAndGet();
        ActiveJob job = new ActiveJob(
            server,
            jobId,
            plan.blueprintId(),
            plan.dimension(),
            plan.anchor(),
            plan.placements(),
            plan.affectedCells(),
            MODE_CREATIVE,
            false
        );

        synchronized (jobLock) {
            if (activeJob != null) {
                return ToolResult.failure("A creative build is already in progress", "BUILD_IN_PROGRESS");
            }
            activeJob = job;
            latestProgress.set(new BuildProgressSnapshot(
                jobId,
                plan.blueprintId(),
                MODE_CREATIVE,
                "QUEUED",
                0,
                plan.placements().size(),
                0,
                0L,
                server.getCurrentSmoothedTickTime(),
                null,
                undoStack.size()
            ));
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("jobId", jobId);
        payload.addProperty("blueprintId", plan.blueprintId());
        payload.addProperty("state", "QUEUED");
        payload.addProperty("totalBlocks", plan.placements().size());
        payload.addProperty("affectedCells", plan.affectedCells().size());
        return ToolResult.success("Creative build queued", payload.toString());
    }

    public ToolResult submitUndo(MinecraftServer server) {
        if (server == null) {
            return ToolResult.failure("Server is unavailable", "CREATIVE_AUTHORITY_UNAVAILABLE");
        }

        ActiveJob job;
        int remainingDepth;
        synchronized (jobLock) {
            if (activeJob != null) {
                return ToolResult.failure("A creative build is already in progress", "BUILD_IN_PROGRESS");
            }
            Optional<CreativeUndoEntry> entryOpt = undoStack.pop();
            if (entryOpt.isEmpty()) {
                return ToolResult.failure("No Creative build available to undo", "UNDO_STACK_EMPTY");
            }
            CreativeUndoEntry entry = entryOpt.get();
            if (resolveLevel(server, entry.dimension()) == null) {
                undoStack.push(entry);
                return ToolResult.failure(
                    "Target dimension is not loaded: " + entry.dimension().value(),
                    "DIMENSION_NOT_LOADED"
                );
            }
            String jobId = "undo-" + jobSequence.incrementAndGet();
            BlockPos3i anchor = entry.restorePlacements().isEmpty()
                ? new BlockPos3i(0, 0, 0)
                : entry.restorePlacements().getFirst().worldPos();
            job = new ActiveJob(
                server,
                jobId,
                entry.blueprintId(),
                entry.dimension(),
                anchor,
                entry.restorePlacements(),
                entry.affectedCells(),
                MODE_CREATIVE_UNDO,
                true
            );
            activeJob = job;
            remainingDepth = undoStack.size();
            latestProgress.set(new BuildProgressSnapshot(
                jobId,
                entry.blueprintId(),
                MODE_CREATIVE_UNDO,
                "QUEUED",
                0,
                entry.restorePlacements().size(),
                0,
                0L,
                server.getCurrentSmoothedTickTime(),
                null,
                remainingDepth
            ));
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("jobId", job.jobId);
        payload.addProperty("blueprintId", job.blueprintId);
        payload.addProperty("state", "QUEUED");
        payload.addProperty("totalBlocks", job.placements.size());
        payload.addProperty("undoStackDepth", remainingDepth);
        return ToolResult.success("Creative undo queued", payload.toString());
    }

    public void onEndServerTick(MinecraftServer server) {
        ActiveJob job;
        synchronized (jobLock) {
            job = activeJob;
        }
        if (job == null || job.server != server || job.cancelled) {
            return;
        }

        double mspt = server.getCurrentSmoothedTickTime();
        ServerLevel level = resolveLevel(server, job.dimension);
        if (level == null) {
            BuildProgressSnapshot failed = new BuildProgressSnapshot(
                job.jobId,
                job.blueprintId,
                job.mode,
                "FAILED",
                job.placedBlocks,
                job.placements.size(),
                job.failedBlocks,
                job.elapsedTicks,
                mspt,
                "Target dimension unloaded: " + job.dimension.value(),
                undoStack.size()
            );
            synchronized (jobLock) {
                if (activeJob == job && !job.cancelled) {
                    activeJob = null;
                    latestProgress.set(failed);
                }
            }
            return;
        }

        long deadline = System.nanoTime() + TICK_BUDGET_NANOS;
        int processedThisTick = 0;
        job.elapsedTicks++;
        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();

        while (!job.cancelled && job.cursor < job.placements.size() && processedThisTick < MAX_BLOCKS_PER_TICK) {
            if (processedThisTick > 0 && System.nanoTime() >= deadline) {
                break;
            }
            CreativePlacement placement = job.placements.get(job.cursor++);
            BlockPos3i worldPos = placement.worldPos();
            if (level.isOutsideBuildHeight(worldPos.y())) {
                job.failedBlocks++;
                job.lastError = "Block outside build height at "
                    + worldPos.x() + "," + worldPos.y() + "," + worldPos.z();
                processedThisTick++;
                continue;
            }

            Optional<BlockState> targetOpt = ServerBlockStateMapper.toMcState(placement.state());
            if (targetOpt.isEmpty()) {
                job.failedBlocks++;
                job.lastError = "Unknown block state: " + placement.state().blockId();
                processedThisTick++;
                continue;
            }

            mutablePos.set(worldPos.x(), worldPos.y(), worldPos.z());
            if (!job.isUndo) {
                BlockStateSpec existingSpec = ServerBlockStateMapper.toSpec(level.getBlockState(mutablePos));
                job.recorder.recordBeforeWrite(worldPos, existingSpec);
            }
            level.setBlock(mutablePos.immutable(), targetOpt.get(), PLACEMENT_FLAGS, 0);
            job.placedBlocks++;
            processedThisTick++;
        }

        if (job.cancelled) {
            return;
        }

        if (job.cursor >= job.placements.size()) {
            if (!job.isUndo) {
                CreativeUndoEntry undoEntry = job.recorder.buildEntry();
                if (!undoEntry.restorePlacements().isEmpty()) {
                    undoStack.push(undoEntry);
                }
            }
            int placedBlocks = job.placedBlocks;
            int totalBlocks = job.placements.size();
            int failedBlocks = job.failedBlocks;
            BuildProgressSnapshot completed = new BuildProgressSnapshot(
                job.jobId,
                job.blueprintId,
                job.mode,
                "COMPLETED",
                placedBlocks,
                totalBlocks,
                failedBlocks,
                job.elapsedTicks,
                mspt,
                job.lastError,
                undoStack.size()
            );
            synchronized (jobLock) {
                if (activeJob != job || job.cancelled) {
                    return;
                }
                activeJob = null;
                latestProgress.set(completed);
            }
            BuildCompletionListener listener = completionListener.get();
            if (listener != null) {
                listener.onBuildCompleted(
                    job.jobId,
                    job.blueprintId,
                    job.dimension,
                    job.anchor,
                    job.affectedCells,
                    job.isUndo,
                    placedBlocks,
                    totalBlocks,
                    failedBlocks
                );
            }
            return;
        }

        BuildProgressSnapshot running = new BuildProgressSnapshot(
            job.jobId,
            job.blueprintId,
            job.mode,
            "RUNNING",
            job.placedBlocks,
            job.placements.size(),
            job.failedBlocks,
            job.elapsedTicks,
            mspt,
            job.lastError,
            undoStack.size()
        );
        synchronized (jobLock) {
            if (activeJob == job && !job.cancelled) {
                latestProgress.set(running);
            }
        }
    }

    public void clearForDisconnect() {
        synchronized (jobLock) {
            if (activeJob != null) {
                activeJob.cancelled = true;
                activeJob = null;
            }
            undoStack.clear();
            latestProgress.set(BuildProgressSnapshot.idle());
        }
    }

    private static ServerLevel resolveLevel(MinecraftServer server, DimensionId dimension) {
        Identifier id = Identifier.tryParse(dimension.value());
        if (id == null) {
            return null;
        }
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, id);
        return server.getLevel(key);
    }

    private static final class ActiveJob {
        private final MinecraftServer server;
        private final String jobId;
        private final String blueprintId;
        private final DimensionId dimension;
        private final BlockPos3i anchor;
        private final List<CreativePlacement> placements;
        private final Set<CellKey> affectedCells;
        private final String mode;
        private final boolean isUndo;
        private final CreativeUndoRecorder recorder;
        private volatile boolean cancelled;
        private int cursor;
        private int placedBlocks;
        private int failedBlocks;
        private long elapsedTicks;
        private String lastError;

        private ActiveJob(
            MinecraftServer server,
            String jobId,
            String blueprintId,
            DimensionId dimension,
            BlockPos3i anchor,
            List<CreativePlacement> placements,
            Set<CellKey> affectedCells,
            String mode,
            boolean isUndo
        ) {
            this.server = server;
            this.jobId = jobId;
            this.blueprintId = blueprintId;
            this.dimension = dimension;
            this.anchor = anchor;
            this.placements = placements;
            this.affectedCells = affectedCells;
            this.mode = mode;
            this.isUndo = isUndo;
            this.recorder = isUndo ? null : new CreativeUndoRecorder(jobId, blueprintId, dimension);
        }
    }
}
