package dev.mine3d.adapter;

import dev.mine3d.spatial.BlockPos3i;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class LineOfSightChecker {
    static final double STANDING_EYE_HEIGHT = 1.62;
    static final double CROUCHING_EYE_HEIGHT = 1.27;
    private static final double FACE_INWARD_EPSILON = 0.02;

    private LineOfSightChecker() {
    }

    record RayCheck(boolean clear, String occluderBlock) {
        static final RayCheck CLEAR = new RayCheck(true, "none");

        static RayCheck blocked(String blockId) {
            return new RayCheck(false, blockId == null || blockId.isBlank() ? "unknown" : blockId);
        }
    }

    static Vec3 eyePosForCandidate(BlockPos3i standTile, boolean crouch) {
        return new Vec3(
            standTile.x() + 0.5,
            standTile.y() + (crouch ? CROUCHING_EYE_HEIGHT : STANDING_EYE_HEIGHT),
            standTile.z() + 0.5
        );
    }

    static boolean isSolidSupport(ClientLevel level, BlockPos3i pos) {
        if (level.isOutsideBuildHeight(pos.y()) || !level.hasChunk(pos.chunkX(), pos.chunkZ())) {
            return false;
        }
        BlockPos mcPos = new BlockPos(pos.x(), pos.y(), pos.z());
        BlockState state = level.getBlockState(mcPos);
        if (state.isAir() || state.canBeReplaced() || !state.getFluidState().isEmpty()) {
            return false;
        }
        return BlockClassifier.isSolid(state, level, mcPos);
    }

    static String blockIdAt(ClientLevel level, BlockPos3i pos) {
        if (level.isOutsideBuildHeight(pos.y()) || !level.hasChunk(pos.chunkX(), pos.chunkZ())) {
            return "unloaded";
        }
        BlockPos mcPos = new BlockPos(pos.x(), pos.y(), pos.z());
        return BlockClassifier.lookupBlockId(level.getBlockState(mcPos));
    }

    static Vec3 nudgeInward(Vec3 hitVec, Direction clickFace) {
        return new Vec3(
            hitVec.x - clickFace.getStepX() * FACE_INWARD_EPSILON,
            hitVec.y - clickFace.getStepY() * FACE_INWARD_EPSILON,
            hitVec.z - clickFace.getStepZ() * FACE_INWARD_EPSILON
        );
    }

    static RayCheck checkPlacement(
        ClientLevel level,
        Entity entity,
        Vec3 eyePos,
        BlockPos3i supportPos,
        Direction clickFace,
        Vec3 hitVec
    ) {
        Vec3 target = nudgeInward(hitVec, clickFace);
        BlockHitResult hit = level.clip(new ClipContext(
            eyePos,
            target,
            ClipContext.Block.OUTLINE,
            ClipContext.Fluid.NONE,
            entity
        ));
        if (hit.getType() == HitResult.Type.BLOCK) {
            BlockPos hitPos = hit.getBlockPos();
            if (hitPos.getX() != supportPos.x()
                || hitPos.getY() != supportPos.y()
                || hitPos.getZ() != supportPos.z()) {
                return RayCheck.blocked(BlockClassifier.lookupBlockId(level.getBlockState(hitPos)));
            }
            if (hit.getDirection() == clickFace) {
                return RayCheck.CLEAR;
            }
            BlockState supportState = level.getBlockState(hitPos);
            if (!supportState.isSolidRender()) {
                return RayCheck.CLEAR;
            }
            return RayCheck.blocked(BlockClassifier.lookupBlockId(supportState) + ":" + hit.getDirection().getName());
        }
        BlockPos mcSupport = new BlockPos(supportPos.x(), supportPos.y(), supportPos.z());
        if (!level.isOutsideBuildHeight(supportPos.y())
            && level.hasChunk(supportPos.chunkX(), supportPos.chunkZ())
            && !level.getBlockState(mcSupport).isSolidRender()) {
            return RayCheck.CLEAR;
        }
        return RayCheck.blocked("miss");
    }

    static RayCheck checkTarget(
        ClientLevel level,
        Entity entity,
        Vec3 eyePos,
        BlockPos3i targetPos,
        Vec3 targetPoint
    ) {
        BlockHitResult hit = level.clip(new ClipContext(
            eyePos,
            targetPoint,
            ClipContext.Block.OUTLINE,
            ClipContext.Fluid.NONE,
            entity
        ));
        if (hit.getType() != HitResult.Type.BLOCK) {
            return RayCheck.blocked("miss");
        }
        BlockPos hitPos = hit.getBlockPos();
        if (hitPos.getX() == targetPos.x()
            && hitPos.getY() == targetPos.y()
            && hitPos.getZ() == targetPos.z()) {
            return RayCheck.CLEAR;
        }
        return RayCheck.blocked(BlockClassifier.lookupBlockId(level.getBlockState(hitPos)));
    }
}
