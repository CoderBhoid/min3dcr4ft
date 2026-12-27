package dev.mine3d.body;

public record AimConfig(
    boolean enabled,
    float toleranceDegrees,
    int settleTicksBeforeAct,
    int postActHoldTicks,
    float maxLookStepDegrees
) {
    public AimConfig {
        if (!Float.isFinite(toleranceDegrees) || toleranceDegrees <= 0.0f) {
            throw new IllegalArgumentException("toleranceDegrees must be finite and > 0");
        }
        if (settleTicksBeforeAct < 0) {
            throw new IllegalArgumentException("settleTicksBeforeAct must be >= 0");
        }
        if (postActHoldTicks < 0) {
            throw new IllegalArgumentException("postActHoldTicks must be >= 0");
        }
        if (!Float.isFinite(maxLookStepDegrees) || maxLookStepDegrees < 0.0f) {
            throw new IllegalArgumentException("maxLookStepDegrees must be finite and >= 0");
        }
    }

    public static AimConfig defaults() {
        return new AimConfig(true, 4.5f, 1, 3, 20.0f);
    }
}
