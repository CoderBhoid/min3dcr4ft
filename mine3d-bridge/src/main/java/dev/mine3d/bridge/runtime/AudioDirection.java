package dev.mine3d.bridge.runtime;

public final class AudioDirection {
    private static final String[] SECTORS = {
        "front",
        "front-right",
        "right",
        "back-right",
        "back",
        "back-left",
        "left",
        "front-left"
    };

    private AudioDirection() {
    }

    public static String classify(double dx, double dy, double dz, float playerYawDegrees, boolean isRelative) {
        if (isRelative) {
            return "self";
        }
        double horizDist = Math.hypot(dx, dz);
        if (horizDist < 0.5) {
            if (dy > 1.0) {
                return "above";
            }
            if (dy < -1.0) {
                return "below";
            }
            return "self";
        }

        double yawRad = Math.toRadians(playerYawDegrees);
        double forwardX = -Math.sin(yawRad);
        double forwardZ = Math.cos(yawRad);
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);

        double forward = dx * forwardX + dz * forwardZ;
        double right = dx * rightX + dz * rightZ;
        double angleDeg = Math.toDegrees(Math.atan2(right, forward));
        if (angleDeg < 0.0) {
            angleDeg += 360.0;
        }
        int sectorIndex = (int) Math.floor((angleDeg + 22.5) / 45.0) % SECTORS.length;
        String base = SECTORS[sectorIndex];

        if (Math.abs(dy) > 2.0 && Math.abs(dy) > horizDist * 0.75) {
            return base + (dy > 0.0 ? "-above" : "-below");
        }
        return base;
    }
}
