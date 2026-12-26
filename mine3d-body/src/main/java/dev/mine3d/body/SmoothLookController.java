package dev.mine3d.body;

public final class SmoothLookController {
    private static final float MIN_PITCH = -90.0f;
    private static final float MAX_PITCH = 90.0f;

    private SmoothLookController() {
    }

    public static float wrapDegrees(float degrees) {
        double wrapped = (degrees + 180.0) % 360.0;
        if (wrapped < 0.0) {
            wrapped += 360.0;
        }
        float result = (float) (wrapped - 180.0);
        return result >= 180.0f ? -180.0f : result;
    }

    public static float stepYaw(float currentYaw, float targetYaw, float maxStepDegrees) {
        requireValidStep(maxStepDegrees);
        float delta = wrapDegrees(targetYaw - currentYaw);
        if (delta > maxStepDegrees) {
            delta = maxStepDegrees;
        } else if (delta < -maxStepDegrees) {
            delta = -maxStepDegrees;
        }
        return wrapDegrees(currentYaw + delta);
    }

    public static float stepPitch(float currentPitch, float targetPitch, float maxStepDegrees) {
        requireValidStep(maxStepDegrees);
        float clampedCurrent = clampPitch(currentPitch);
        float clampedTarget = clampPitch(targetPitch);
        float delta = clampedTarget - clampedCurrent;
        if (delta > maxStepDegrees) {
            delta = maxStepDegrees;
        } else if (delta < -maxStepDegrees) {
            delta = -maxStepDegrees;
        }
        return clampPitch(clampedCurrent + delta);
    }

    public static float yawToward(double dx, double dz) {
        if (dx == 0.0 && dz == 0.0) {
            return 0.0f;
        }
        return wrapDegrees((float) Math.toDegrees(Math.atan2(-dx, dz)));
    }

    public static float pitchToward(double dx, double dy, double dz) {
        double horizDist = Math.hypot(dx, dz);
        if (horizDist == 0.0 && dy == 0.0) {
            return 0.0f;
        }
        return clampPitch((float) -Math.toDegrees(Math.atan2(dy, horizDist)));
    }

    private static float clampPitch(float pitch) {
        return Math.max(MIN_PITCH, Math.min(MAX_PITCH, pitch));
    }

    private static void requireValidStep(float maxStepDegrees) {
        if (!Float.isFinite(maxStepDegrees) || maxStepDegrees < 0.0f) {
            throw new IllegalArgumentException("maxStepDegrees must be finite and >= 0");
        }
    }
}
