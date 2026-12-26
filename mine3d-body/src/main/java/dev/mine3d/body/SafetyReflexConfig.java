package dev.mine3d.body;

public record SafetyReflexConfig(
    int maxSafeDrop,
    int criticalAirTicks,
    int autoEatFoodThreshold,
    double autoEatHealthThreshold,
    double creeperThreatDistance,
    double suddenDamageThreshold
) {
    public SafetyReflexConfig {
        if (maxSafeDrop < 0) {
            throw new IllegalArgumentException("maxSafeDrop must be >= 0");
        }
        if (criticalAirTicks < 0) {
            throw new IllegalArgumentException("criticalAirTicks must be >= 0");
        }
        if (autoEatFoodThreshold < 0) {
            throw new IllegalArgumentException("autoEatFoodThreshold must be >= 0");
        }
        if (!Double.isFinite(autoEatHealthThreshold) || autoEatHealthThreshold < 0.0) {
            throw new IllegalArgumentException("autoEatHealthThreshold must be finite and >= 0");
        }
        if (!Double.isFinite(creeperThreatDistance) || creeperThreatDistance < 0.0) {
            throw new IllegalArgumentException("creeperThreatDistance must be finite and >= 0");
        }
        if (!Double.isFinite(suddenDamageThreshold) || suddenDamageThreshold < 0.0) {
            throw new IllegalArgumentException("suddenDamageThreshold must be finite and >= 0");
        }
    }

    public static SafetyReflexConfig defaults() {
        return new SafetyReflexConfig(3, 60, 14, 14.0, 6.0, 2.0);
    }
}
