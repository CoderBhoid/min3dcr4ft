package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class CreativeBatchPlanner {
    static final Comparator<BlockPos3i> BOTTOM_UP_ORDER =
        Comparator.comparingInt(BlockPos3i::y)
            .thenComparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::z);

    static final Comparator<CreativePlacement> PASS_TWO_ORDER =
        Comparator.<CreativePlacement, Boolean>comparing(p -> p.state().isSecondaryHalf())
            .thenComparing(CreativePlacement::worldPos, BOTTOM_UP_ORDER);

    private CreativeBatchPlanner() {
    }

    public static CreativePlan plan(Blueprint blueprint, DimensionId dimension, BlockPos3i anchor) {
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(anchor, "anchor");

        BlockPos3i min = blueprint.bounds().min();
        int dx = anchor.x() - min.x();
        int dy = anchor.y() - min.y();
        int dz = anchor.z() - min.z();

        List<CreativePlacement> passOne = new ArrayList<>();
        List<CreativePlacement> passTwo = new ArrayList<>();
        Set<CellKey> affectedCells = new LinkedHashSet<>();

        for (Map.Entry<BlockPos3i, BlockStateSpec> entry : blueprint.blocks().entrySet()) {
            BlockStateSpec state = entry.getValue();
            if (state.isAir()) {
                continue;
            }
            BlockPos3i worldPos = entry.getKey().add(dx, dy, dz);
            CreativePlacement placement = new CreativePlacement(worldPos, state);
            if (isPassTwo(state)) {
                passTwo.add(placement);
            } else {
                passOne.add(placement);
            }
            affectedCells.add(CellKey.fromBlockPos(dimension, worldPos));
        }

        passOne.sort(Comparator.comparing(CreativePlacement::worldPos, BOTTOM_UP_ORDER));
        passTwo.sort(PASS_TWO_ORDER);

        List<CreativePlacement> ordered = new ArrayList<>(passOne.size() + passTwo.size());
        ordered.addAll(passOne);
        ordered.addAll(passTwo);
        return new CreativePlan(blueprint.id(), dimension, anchor, ordered, affectedCells);
    }

    static boolean isPassTwo(BlockStateSpec state) {
        if (state.isDoor()
            || state.isBed()
            || state.isDoublePlant()
            || state.isAttachmentBlock()
            || state.isGravityBlock()) {
            return true;
        }
        String p = state.path();
        return p.endsWith("_stairs")
            || p.endsWith("_trapdoor")
            || p.endsWith("_lantern")
            || p.endsWith("_ladder")
            || p.endsWith("_torch");
    }
}
