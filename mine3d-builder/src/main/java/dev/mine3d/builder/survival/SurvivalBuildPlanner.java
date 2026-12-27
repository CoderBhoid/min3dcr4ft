package dev.mine3d.builder.survival;

import dev.mine3d.builder.BlockStateSpec;
import dev.mine3d.builder.PlacementStep;
import dev.mine3d.spatial.BlockPos3i;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

public final class SurvivalBuildPlanner {
    private static final Comparator<BlockPos3i> TOP_DOWN_ORDER =
        Comparator.comparingInt(BlockPos3i::y).reversed()
            .thenComparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::z);

    private SurvivalBuildPlanner() {
    }

    public static List<PlacementStep> translateSteps(List<PlacementStep> steps, BlockPos3i offset) {
        Objects.requireNonNull(steps, "steps");
        Objects.requireNonNull(offset, "offset");
        List<PlacementStep> translated = new ArrayList<>(steps.size());
        for (PlacementStep step : steps) {
            Objects.requireNonNull(step, "step");
            translated.add(new PlacementStep(
                step.target().add(offset.x(), offset.y(), offset.z()),
                step.state(),
                step.supportPos().add(offset.x(), offset.y(), offset.z()),
                step.clickFace(),
                step.hitY(),
                step.yaw(),
                step.pitch(),
                step.requiresScaffold(),
                translatePositions(step.reservedPositions(), offset)
            ));
        }
        return List.copyOf(translated);
    }

    public static List<BlockPos3i> translatePositions(List<BlockPos3i> positions, BlockPos3i offset) {
        Objects.requireNonNull(positions, "positions");
        Objects.requireNonNull(offset, "offset");
        List<BlockPos3i> translated = new ArrayList<>(positions.size());
        for (BlockPos3i pos : positions) {
            translated.add(Objects.requireNonNull(pos, "position").add(offset.x(), offset.y(), offset.z()));
        }
        return List.copyOf(translated);
    }

    public static int nextPendingStepIndex(
        List<PlacementStep> translatedSteps,
        int startCursor,
        Function<BlockPos3i, BlockStateSpec> liveStateReader
    ) {
        Objects.requireNonNull(translatedSteps, "translatedSteps");
        Objects.requireNonNull(liveStateReader, "liveStateReader");
        if (startCursor < 0) {
            throw new IllegalArgumentException("startCursor must be >= 0");
        }
        int cursor = startCursor;
        while (cursor < translatedSteps.size()) {
            PlacementStep step = translatedSteps.get(cursor);
            if (!step.state().equals(liveStateReader.apply(step.target()))) {
                return cursor;
            }
            Optional<BlockPos3i> secOffset = step.state().secondaryHalfOffset();
            if (secOffset.isPresent()) {
                BlockPos3i secPos = step.target().add(secOffset.get().x(), secOffset.get().y(), secOffset.get().z());
                if (step.reservedPositions().contains(secPos)
                    && !step.state().secondaryHalfState().equals(liveStateReader.apply(secPos))) {
                    return cursor;
                }
            }
            cursor++;
        }
        return cursor;
    }

    public static List<BlockPos3i> safeTeardownOrder(
        Set<BlockPos3i> placedScaffolds,
        Set<BlockPos3i> realBlueprintPositions
    ) {
        Objects.requireNonNull(placedScaffolds, "placedScaffolds");
        Objects.requireNonNull(realBlueprintPositions, "realBlueprintPositions");
        List<BlockPos3i> ordered = new ArrayList<>();
        for (BlockPos3i pos : placedScaffolds) {
            Objects.requireNonNull(pos, "scaffold position");
            if (!realBlueprintPositions.contains(pos)) {
                ordered.add(pos);
            }
        }
        ordered.sort(TOP_DOWN_ORDER);
        return List.copyOf(ordered);
    }

    public static boolean shouldRetry(Map<Integer, Integer> retriesByStep, int stepIndex, int maxRetries) {
        Objects.requireNonNull(retriesByStep, "retriesByStep");
        if (stepIndex < 0) {
            throw new IllegalArgumentException("stepIndex must be >= 0");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be >= 0");
        }
        return retriesByStep.getOrDefault(stepIndex, 0) < maxRetries;
    }
}
