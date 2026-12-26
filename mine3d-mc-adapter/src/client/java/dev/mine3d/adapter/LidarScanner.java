package dev.mine3d.adapter;

import dev.mine3d.bridge.runtime.LidarHit;
import dev.mine3d.bridge.runtime.LidarRaySpec;
import dev.mine3d.bridge.runtime.LidarRequest;
import dev.mine3d.bridge.runtime.LidarResult;
import dev.mine3d.spatial.BlockPos3i;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class LidarScanner {
    private LidarScanner() {
    }

    public static LidarResult scan(ClientLevel level, LocalPlayer player, LidarRequest request) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(request, "request");

        Vec3 eyePos = player.getEyePosition();
        float baseYaw = player.getYRot();
        float basePitch = player.getXRot();
        double maxDist = request.maxDistance();
        List<LidarHit> hits = new ArrayList<>(request.rays().size());

        for (LidarRaySpec ray : request.rays()) {
            double absYaw = baseYaw + ray.relYawDegrees();
            double absPitch = Math.max(-90.0, Math.min(90.0, basePitch + ray.relPitchDegrees()));
            double yawRad = Math.toRadians(absYaw);
            double pitchRad = Math.toRadians(absPitch);
            double cosPitch = Math.cos(pitchRad);

            double dirX = -Math.sin(yawRad) * cosPitch;
            double dirY = -Math.sin(pitchRad);
            double dirZ = Math.cos(yawRad) * cosPitch;

            Vec3 endPos = eyePos.add(dirX * maxDist, dirY * maxDist, dirZ * maxDist);
            BlockHitResult hit = level.clip(new ClipContext(
                eyePos,
                endPos,
                ClipContext.Block.OUTLINE,
                ClipContext.Fluid.ANY,
                player
            ));
            if (hit.getType() == HitResult.Type.BLOCK) {
                BlockPos blockPos = hit.getBlockPos();
                BlockState state = level.getBlockState(blockPos);
                double distance = hit.getLocation().distanceTo(eyePos);
                hits.add(new LidarHit(
                    ray.relYawDegrees(),
                    ray.relPitchDegrees(),
                    true,
                    distance,
                    BlockClassifier.lookupBlockId(state),
                    BlockClassifier.toBlockPos3i(blockPos),
                    hit.getDirection().getName()
                ));
            } else {
                hits.add(new LidarHit(
                    ray.relYawDegrees(),
                    ray.relPitchDegrees(),
                    false,
                    maxDist,
                    null,
                    null,
                    null
                ));
            }
        }

        BlockPos3i origin = BlockClassifier.toBlockPos3i(player.blockPosition());
        return new LidarResult(origin, baseYaw, basePitch, hits, level.getGameTime());
    }
}
