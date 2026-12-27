package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class CreativeUndoRecorder {
    private final String jobId;
    private final String blueprintId;
    private final DimensionId dimension;
    private final Map<BlockPos3i, BlockStateSpec> originals = new LinkedHashMap<>();

    public CreativeUndoRecorder(String jobId, String blueprintId, DimensionId dimension) {
        this.jobId = Objects.requireNonNull(jobId, "jobId");
        this.blueprintId = Objects.requireNonNull(blueprintId, "blueprintId");
        if (jobId.isBlank()) {
            throw new IllegalArgumentException("jobId must not be blank");
        }
        if (blueprintId.isBlank()) {
            throw new IllegalArgumentException("blueprintId must not be blank");
        }
        this.dimension = Objects.requireNonNull(dimension, "dimension");
    }

    public void recordBeforeWrite(BlockPos3i worldPos, BlockStateSpec originalState) {
        Objects.requireNonNull(worldPos, "worldPos");
        Objects.requireNonNull(originalState, "originalState");
        originals.putIfAbsent(worldPos, originalState);
    }

    public CreativeUndoEntry buildEntry() {
        List<CreativePlacement> passOne = new ArrayList<>();
        List<CreativePlacement> passTwo = new ArrayList<>();
        Set<CellKey> affectedCells = new LinkedHashSet<>();

        for (Map.Entry<BlockPos3i, BlockStateSpec> entry : originals.entrySet()) {
            BlockPos3i pos = entry.getKey();
            BlockStateSpec state = entry.getValue();
            CreativePlacement placement = new CreativePlacement(pos, state);
            if (CreativeBatchPlanner.isPassTwo(state)) {
                passTwo.add(placement);
            } else {
                passOne.add(placement);
            }
            affectedCells.add(CellKey.fromBlockPos(dimension, pos));
        }

        passOne.sort(Comparator.comparing(CreativePlacement::worldPos, CreativeBatchPlanner.BOTTOM_UP_ORDER));
        passTwo.sort(CreativeBatchPlanner.PASS_TWO_ORDER);

        List<CreativePlacement> ordered = new ArrayList<>(passOne.size() + passTwo.size());
        ordered.addAll(passOne);
        ordered.addAll(passTwo);
        return new CreativeUndoEntry(jobId, blueprintId, dimension, ordered, affectedCells);
    }
}
