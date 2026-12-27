package dev.mine3d.body;

import java.util.Objects;

public final class AimActionGate {
    private String activeTargetKey;
    private AimPhase phase = AimPhase.IDLE;
    private int settleElapsed;
    private int postHoldElapsed;
    private boolean actionFired;

    public AimDecision update(
        String targetKey,
        float currentYaw,
        float currentPitch,
        float targetYaw,
        float targetPitch,
        AimConfig config
    ) {
        return update(targetKey, currentYaw, currentPitch, targetYaw, targetPitch, config, true);
    }

    public AimDecision update(
        String targetKey,
        float currentYaw,
        float currentPitch,
        float targetYaw,
        float targetPitch,
        AimConfig config,
        boolean readyToAct
    ) {
        Objects.requireNonNull(targetKey, "targetKey");
        Objects.requireNonNull(config, "config");

        if (!Objects.equals(activeTargetKey, targetKey)) {
            reset();
            activeTargetKey = targetKey;
            phase = AimPhase.AIMING;
        }

        float yawErr = Math.abs(SmoothLookController.wrapDegrees(targetYaw - currentYaw));
        float pitchErr = Math.abs(targetPitch - currentPitch);
        float nextYaw = SmoothLookController.stepYaw(currentYaw, targetYaw, config.maxLookStepDegrees());
        float nextPitch = SmoothLookController.stepPitch(currentPitch, targetPitch, config.maxLookStepDegrees());

        if (!config.enabled()) {
            if (!readyToAct) {
                phase = AimPhase.AIMING;
                return new AimDecision(AimPhase.AIMING, nextYaw, nextPitch, false, true, false, yawErr, pitchErr, 0);
            }
            if (!actionFired) {
                actionFired = true;
                phase = AimPhase.ACT_AND_SWING;
                return new AimDecision(AimPhase.ACT_AND_SWING, targetYaw, targetPitch, true, true, false, yawErr, pitchErr, 0);
            }
            phase = AimPhase.IDLE;
            return new AimDecision(AimPhase.IDLE, targetYaw, targetPitch, false, false, false, yawErr, pitchErr, 0);
        }

        if (actionFired) {
            if (postHoldElapsed < config.postActHoldTicks()) {
                postHoldElapsed++;
                phase = AimPhase.POST_HOLD;
                return new AimDecision(AimPhase.POST_HOLD, nextYaw, nextPitch, false, true, true, yawErr, pitchErr, settleElapsed);
            }
            phase = AimPhase.IDLE;
            return new AimDecision(AimPhase.IDLE, nextYaw, nextPitch, false, false, false, yawErr, pitchErr, settleElapsed);
        }

        boolean aligned = yawErr <= config.toleranceDegrees() && pitchErr <= config.toleranceDegrees();
        if (!aligned) {
            settleElapsed = 0;
            phase = AimPhase.AIMING;
            return new AimDecision(AimPhase.AIMING, nextYaw, nextPitch, false, true, false, yawErr, pitchErr, 0);
        }

        if (settleElapsed < config.settleTicksBeforeAct()) {
            settleElapsed++;
            phase = AimPhase.SETTLE;
            return new AimDecision(AimPhase.SETTLE, nextYaw, nextPitch, false, true, false, yawErr, pitchErr, settleElapsed);
        }

        if (!readyToAct) {
            phase = AimPhase.SETTLE;
            return new AimDecision(AimPhase.SETTLE, nextYaw, nextPitch, false, true, false, yawErr, pitchErr, settleElapsed);
        }

        actionFired = true;
        postHoldElapsed = 0;
        phase = AimPhase.ACT_AND_SWING;
        return new AimDecision(AimPhase.ACT_AND_SWING, nextYaw, nextPitch, true, true, false, yawErr, pitchErr, settleElapsed);
    }

    public AimPhase phase() {
        return phase;
    }

    public String activeTargetKey() {
        return activeTargetKey;
    }

    public boolean isActionFired() {
        return actionFired;
    }

    public boolean isPostHoldActive() {
        return phase == AimPhase.POST_HOLD;
    }

    public int settledTicks() {
        return settleElapsed;
    }

    public void reset() {
        activeTargetKey = null;
        phase = AimPhase.IDLE;
        settleElapsed = 0;
        postHoldElapsed = 0;
        actionFired = false;
    }
}
