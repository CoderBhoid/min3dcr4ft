package dev.mine3d.spatial;

import java.util.Objects;

public record EntitySighting(
    String entityId,
    String type,
    BlockPos3i lastPos,
    long lastSeenTick,
    long ttlTicks
) {
    public EntitySighting {
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(lastPos, "lastPos");
        if (entityId.isBlank()) {
            throw new IllegalArgumentException("entityId must not be blank");
        }
        if (type.isBlank()) {
            throw new IllegalArgumentException("type must not be blank");
        }
        if (ttlTicks < 0) {
            throw new IllegalArgumentException("ttlTicks must be >= 0, got " + ttlTicks);
        }
    }

    public boolean isExpired(long currentTick) {
        return currentTick - lastSeenTick >= ttlTicks;
    }
}
