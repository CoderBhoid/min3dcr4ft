package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Objects;

public final class BridgeController {
    private static final double SNEAK_EYE_HEIGHT = 1.27;
    private static final double STAND_EYE_HEIGHT = 1.62;
    private static final double NINJA_YAW_OFFSET_DEG = 135.0;
    private static final double SAFE_YAW_OFFSET_DEG = 180.0;
    private static final float NINJA_ALIGN_TOL_DEG = 15.0f;
    private static final float SAFE_ALIGN_TOL_DEG = 20.0f;
    private static final double NINJA_UNSNEAK_PROGRESS_LIMIT = 0.12;
    private static final double PLACE_MIN_PROGRESS = 0.50;
    private static final double LOS_STOP_PROGRESS = 0.52;
    private static final double EDGE_STOP_PROGRESS = 0.66;

    public record BridgeTickInput(
        BlockPos3i foothold,
        BlockPos3i targetBlock,
        BridgeMode mode,
        double posX,
        double posY,
        double posZ,
        float currentYaw,
        float currentPitch,
        boolean onGround,
        boolean isSneaking,
        boolean targetSolidNow,
        boolean supportSolidNow,
        boolean losClearNow,
        boolean hasBridgeBlock,
        AimConfig aimConfig,
        int jitterTicks
    ) {
        public BridgeTickInput {
            Objects.requireNonNull(foothold, "foothold");
            Objects.requireNonNull(targetBlock, "targetBlock");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(aimConfig, "aimConfig");
            if (mode == BridgeMode.NONE) {
                throw new IllegalArgumentException("mode must not be NONE");
            }
            if (jitterTicks < 0) {
                throw new IllegalArgumentException("jitterTicks must be >= 0");
            }
        }
    }

    public record BridgeTickOutput(
        BodyIntent intent,
        boolean shouldPlaceBlock,
        boolean stepCompleted,
        boolean outOfBlocks,
        boolean holdingEdge,
        String phase,
        AimDecision aim
    ) {
    }

    private final AimActionGate aimGate = new AimActionGate();
    private BlockPos3i activeFoothold;
    private BlockPos3i activeTarget;
    private int completeWaitTicks;
    private String phase = "IDLE";

    public BridgeTickOutput tick(BridgeTickInput input) {
        Objects.requireNonNull(input, "input");

        if (!Objects.equals(activeFoothold, input.foothold())
            || !Objects.equals(activeTarget, input.targetBlock())) {
            activeFoothold = input.foothold();
            activeTarget = input.targetBlock();
            completeWaitTicks = 0;
            aimGate.reset();
        }

        int dx = input.targetBlock().x() - input.foothold().x();
        int dz = input.targetBlock().z() - input.foothold().z();
        float travelYaw = SmoothLookController.yawToward(dx, dz);
        boolean ninja = input.mode() == BridgeMode.NINJA;
        float desiredYaw = SmoothLookController.wrapDegrees(
            (float) (travelYaw + (ninja ? NINJA_YAW_OFFSET_DEG : SAFE_YAW_OFFSET_DEG))
        );

        double hitX = input.foothold().x() + 0.5 + 0.5 * dx;
        double hitY = input.foothold().y() + 0.5;
        double hitZ = input.foothold().z() + 0.5 + 0.5 * dz;
        double eyeY = input.posY() + (input.isSneaking() ? SNEAK_EYE_HEIGHT : STAND_EYE_HEIGHT);
        float desiredPitch = SmoothLookController.pitchToward(
            hitX - input.posX(),
            hitY - eyeY,
            hitZ - input.posZ()
        );

        double progress = (input.posX() - (input.foothold().x() + 0.5)) * dx
            + (input.posZ() - (input.foothold().z() + 0.5)) * dz;

        boolean readyToPlace = input.isSneaking()
            && progress >= PLACE_MIN_PROGRESS
            && input.supportSolidNow()
            && input.losClearNow()
            && input.hasBridgeBlock()
            && !input.targetSolidNow();

        String targetKey = "bridge:" + input.foothold().toKeyString() + "->" + input.targetBlock().toKeyString();
        AimDecision aim = aimGate.update(
            targetKey,
            input.currentYaw(),
            input.currentPitch(),
            desiredYaw,
            desiredPitch,
            input.aimConfig(),
            readyToPlace
        );

        if (!input.hasBridgeBlock()) {
            phase = "OUT_OF_BLOCKS";
            BodyIntent intent = new BodyIntent(
                false, false, false, false, false, true, false, false,
                null, null, aim.yaw(), aim.pitch(), false
            );
            return new BridgeTickOutput(intent, false, false, true, true, phase, aim);
        }

        if (input.targetSolidNow()) {
            boolean keepSneakOnWait = true;
            if (completeWaitTicks < input.jitterTicks()) {
                completeWaitTicks++;
                phase = "PLACE_WAIT";
                BodyIntent waitIntent = new BodyIntent(
                    false, false, false, false, false, keepSneakOnWait, false, false,
                    null, null, aim.yaw(), aim.pitch(), false
                );
                return new BridgeTickOutput(waitIntent, false, false, false, true, phase, aim);
            }
            boolean sneak = input.mode() == BridgeMode.SAFE_SNEAK;
            BodyIntent intent = new BodyIntent(
                false, false, false, false, false, sneak, false, false,
                null, null, aim.yaw(), aim.pitch(), false
            );
            phase = "STEP_COMPLETE";
            return new BridgeTickOutput(intent, false, true, false, sneak, phase, aim);
        }

        boolean sneak;
        boolean backward;
        boolean left;
        boolean holdingEdge;
        boolean shouldPlaceBlock = input.isSneaking()
            && progress >= PLACE_MIN_PROGRESS
            && aim.shouldAct()
            && input.supportSolidNow()
            && input.losClearNow()
            && input.hasBridgeBlock();

        if (progress < NINJA_UNSNEAK_PROGRESS_LIMIT) {
            float yawDiff = Math.abs(SmoothLookController.wrapDegrees(input.currentYaw() - desiredYaw));
            float alignTol = ninja ? NINJA_ALIGN_TOL_DEG : SAFE_ALIGN_TOL_DEG;
            if (yawDiff > alignTol) {
                sneak = true;
                backward = false;
                left = false;
                holdingEdge = true;
                phase = "ALIGNING";
            } else if (ninja) {
                sneak = false;
                backward = true;
                left = true;
                holdingEdge = false;
                phase = "BACKPEDAL_FAST";
            } else {
                sneak = true;
                backward = true;
                left = false;
                holdingEdge = true;
                phase = "BACKPEDAL_SAFE";
            }
        } else {
            sneak = true;
            holdingEdge = true;
            boolean stopMoving = progress >= EDGE_STOP_PROGRESS
                || (input.losClearNow() && progress >= LOS_STOP_PROGRESS);
            if (stopMoving) {
                backward = false;
                left = false;
                phase = shouldPlaceBlock ? "PLACING" : "HOLD_EDGE";
            } else {
                backward = true;
                left = ninja;
                phase = ninja ? "EDGE_APPROACH_NINJA" : "EDGE_APPROACH_SAFE";
            }
        }

        BodyIntent intent = new BodyIntent(
            false, backward, left, false, false, sneak, false, false,
            null, null, aim.yaw(), aim.pitch(), false
        );
        return new BridgeTickOutput(intent, shouldPlaceBlock, false, false, holdingEdge, phase, aim);
    }

    public void reset() {
        aimGate.reset();
        activeFoothold = null;
        activeTarget = null;
        completeWaitTicks = 0;
        phase = "IDLE";
    }

    public String phase() {
        return phase;
    }
}
