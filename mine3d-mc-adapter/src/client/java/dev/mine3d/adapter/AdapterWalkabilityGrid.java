package dev.mine3d.adapter;

import dev.mine3d.body.CellCondition;
import dev.mine3d.body.WalkabilityGrid;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.HazardKind;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Objects;

final class AdapterWalkabilityGrid implements WalkabilityGrid {
    private final ClientLevel level;
    private final BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos belowPos = new BlockPos.MutableBlockPos();

    AdapterWalkabilityGrid(ClientLevel level) {
        this.level = Objects.requireNonNull(level, "level");
    }

    @Override
    public CellCondition cellAt(BlockPos3i pos) {
        Objects.requireNonNull(pos, "pos");
        int x = pos.x();
        int y = pos.y();
        int z = pos.z();
        if (level.isOutsideBuildHeight(y) || !level.hasChunk(x >> 4, z >> 4)) {
            return CellCondition.SOLID;
        }
        mutablePos.set(x, y, z);
        BlockState state = level.getBlockState(mutablePos);
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty()) {
            if (fluid.is(Fluids.LAVA)) {
                return CellCondition.HAZARD_LAVA;
            }
            if (fluid.is(Fluids.WATER)) {
                return CellCondition.WATER;
            }
        }
        HazardKind hazard = BlockClassifier.hazardKind(state, fluid);
        if (hazard != null) {
            CellCondition mapped = switch (hazard) {
                case LAVA -> CellCondition.HAZARD_LAVA;
                case FIRE -> CellCondition.HAZARD_FIRE;
                case CACTUS -> CellCondition.HAZARD_CACTUS;
                case POWDERED_SNOW -> CellCondition.HAZARD_POWDERED_SNOW;
                case MAGMA, DEEP_DROP -> null;
            };
            if (mapped != null) {
                return mapped;
            }
        }
        VoxelShape shape = state.getCollisionShape(level, mutablePos);
        if (shape.isEmpty()) {
            if (isTallObstacleBelow(x, y - 1, z)) {
                return CellCondition.SOLID;
            }
            return CellCondition.AIR;
        }
        if (shape.max(Direction.Axis.Y) > 1.0) {
            return CellCondition.SOLID;
        }
        return CellCondition.SOLID;
    }

    private boolean isTallObstacleBelow(int x, int belowY, int z) {
        if (level.isOutsideBuildHeight(belowY)) {
            return false;
        }
        belowPos.set(x, belowY, z);
        BlockState belowState = level.getBlockState(belowPos);
        if (belowState.getBlock() instanceof DoorBlock) {
            return true;
        }
        VoxelShape belowShape = belowState.getCollisionShape(level, belowPos);
        return !belowShape.isEmpty() && belowShape.max(Direction.Axis.Y) > 1.0;
    }
}
