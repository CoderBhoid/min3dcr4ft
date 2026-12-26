package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MockVoxelGrid {
    private static final BlockStateSpec AIR = BlockStateSpec.of("minecraft:air");

    private final Map<BlockPos3i, BlockStateSpec> voxels = new HashMap<>();

    public MockVoxelGrid() {
    }

    public MockVoxelGrid(Map<BlockPos3i, BlockStateSpec> initial) {
        Objects.requireNonNull(initial, "initial");
        for (Map.Entry<BlockPos3i, BlockStateSpec> entry : initial.entrySet()) {
            set(entry.getKey(), entry.getValue());
        }
    }

    public BlockStateSpec get(BlockPos3i pos) {
        Objects.requireNonNull(pos, "pos");
        return voxels.getOrDefault(pos, AIR);
    }

    public void set(BlockPos3i pos, BlockStateSpec state) {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(state, "state");
        if (state.isAir()) {
            voxels.remove(pos);
        } else {
            voxels.put(pos, state);
        }
    }

    public void remove(BlockPos3i pos) {
        set(pos, AIR);
    }

    public boolean isSolid(BlockPos3i pos) {
        return !get(pos).isNonSolid();
    }

    public boolean isReplaceable(BlockPos3i pos) {
        BlockStateSpec state = get(pos);
        return state.isAir() || state.isFluid();
    }

    public boolean hasValidSupport(BlockPos3i pos, BlockStateSpec state) {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(state, "state");
        if (state.isAir()) {
            return true;
        }
        if (state.isGravityBlock() || state.isDoor() || state.isBed() || state.isDoublePlant()) {
            return isSolid(pos.add(0, -1, 0));
        }
        if (state.isWallMounted()) {
            Facing facing = state.facingProperty().orElse(Facing.NORTH);
            return isSolid(pos.add(-facing.dx(), 0, -facing.dz()));
        }
        if (state.isLantern()) {
            if ("true".equals(state.properties().get("hanging"))) {
                return isSolid(pos.add(0, 1, 0));
            }
            return isSolid(pos.add(0, -1, 0));
        }
        if (state.isFloorAttached()) {
            return isSolid(pos.add(0, -1, 0));
        }
        for (Face face : Face.values()) {
            if (isSolid(face.offset(pos))) {
                return true;
            }
        }
        return false;
    }

    public void applyStep(PlacementStep step) {
        Objects.requireNonNull(step, "step");
        if (!isReplaceable(step.target())) {
            throw new IllegalStateException("Target position already occupied: " + step.target());
        }
        for (BlockPos3i reserved : step.reservedPositions()) {
            if (!isReplaceable(reserved)) {
                throw new IllegalStateException("Reserved position already occupied: " + reserved);
            }
        }
        if (!hasValidSupport(step.target(), step.state())) {
            throw new IllegalStateException(
                "Invalid support before placing " + step.state().toCanonicalString() + " at " + step.target()
            );
        }
        set(step.target(), step.state());
        Optional<BlockPos3i> secondaryOffset = step.state().secondaryHalfOffset();
        if (secondaryOffset.isPresent()) {
            BlockPos3i secondaryPos = step.target().add(
                secondaryOffset.get().x(),
                secondaryOffset.get().y(),
                secondaryOffset.get().z()
            );
            set(secondaryPos, step.state().secondaryHalfState());
        }
    }

    public Map<BlockPos3i, BlockStateSpec> snapshot() {
        return Collections.unmodifiableMap(new HashMap<>(voxels));
    }
}
