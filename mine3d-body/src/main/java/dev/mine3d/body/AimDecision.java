package dev.mine3d.body;

public record AimDecision(
    AimPhase phase,
    float yaw,
    float pitch,
    boolean shouldAct,
    boolean holdingGaze,
    boolean postHoldActive,
    float yawErrorDegrees,
    float pitchErrorDegrees,
    int settledTicks
) {
}
