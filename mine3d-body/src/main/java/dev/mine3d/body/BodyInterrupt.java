package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Objects;

public record BodyInterrupt(String reason, BlockPos3i pos, boolean suggestedDetour, long tick) {
    public BodyInterrupt {
        Objects.requireNonNull(reason, "reason");
        if (reason.isBlank()) {
            throw new IllegalArgumentException("reason must not be blank");
        }
    }
}
