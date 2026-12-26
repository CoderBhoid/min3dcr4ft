package dev.mine3d.body;

import dev.mine3d.spatial.RelativeVec3;

import java.util.Objects;

public record AudioThreat(
    String soundId,
    RelativeVec3 relativeDirection,
    double distance,
    long tick
) {
    public AudioThreat {
        Objects.requireNonNull(soundId, "soundId");
        Objects.requireNonNull(relativeDirection, "relativeDirection");
        if (soundId.isBlank()) {
            throw new IllegalArgumentException("soundId must not be blank");
        }
        if (!Double.isFinite(distance) || distance < 0.0) {
            throw new IllegalArgumentException("distance must be finite and >= 0");
        }
    }
}
