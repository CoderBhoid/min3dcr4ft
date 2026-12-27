package dev.mine3d.builder.survival;

import dev.mine3d.builder.Blueprint;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.WorldId;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public record SurvivalBuildRecord(
    String jobId,
    String blueprintId,
    WorldId worldId,
    DimensionId dimension,
    BlockPos3i anchor,
    Blueprint blueprint,
    int stepCursor,
    Set<BlockPos3i> scaffoldPlaced,
    int scaffoldTeardownCursor,
    Map<Integer, Integer> retriesByStep,
    SurvivalBuildPhase phase,
    String lastError,
    Map<String, Integer> missingMaterials,
    long elapsedTicks
) {
    public SurvivalBuildRecord {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(blueprintId, "blueprintId");
        if (jobId.isBlank()) {
            throw new IllegalArgumentException("jobId must not be blank");
        }
        if (blueprintId.isBlank()) {
            throw new IllegalArgumentException("blueprintId must not be blank");
        }
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(scaffoldPlaced, "scaffoldPlaced");
        Objects.requireNonNull(retriesByStep, "retriesByStep");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(missingMaterials, "missingMaterials");
        if (stepCursor < 0) {
            throw new IllegalArgumentException("stepCursor must be >= 0");
        }
        if (scaffoldTeardownCursor < 0) {
            throw new IllegalArgumentException("scaffoldTeardownCursor must be >= 0");
        }
        if (elapsedTicks < 0) {
            throw new IllegalArgumentException("elapsedTicks must be >= 0");
        }

        TreeSet<BlockPos3i> scaffoldsCopy = new TreeSet<>(Blueprint.POS_ORDER);
        for (BlockPos3i pos : scaffoldPlaced) {
            scaffoldsCopy.add(Objects.requireNonNull(pos, "scaffold position"));
        }
        scaffoldPlaced = Collections.unmodifiableSet(scaffoldsCopy);

        TreeMap<Integer, Integer> retriesCopy = new TreeMap<>();
        for (Map.Entry<Integer, Integer> entry : retriesByStep.entrySet()) {
            retriesCopy.put(
                Objects.requireNonNull(entry.getKey(), "retry step index"),
                Objects.requireNonNull(entry.getValue(), "retry count")
            );
        }
        retriesByStep = Collections.unmodifiableMap(retriesCopy);

        TreeMap<String, Integer> missingCopy = new TreeMap<>();
        for (Map.Entry<String, Integer> entry : missingMaterials.entrySet()) {
            missingCopy.put(
                Objects.requireNonNull(entry.getKey(), "missing material id"),
                Objects.requireNonNull(entry.getValue(), "missing material count")
            );
        }
        missingMaterials = Collections.unmodifiableMap(missingCopy);
    }
}
