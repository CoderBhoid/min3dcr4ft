package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.RelativeVec3;

import java.util.Objects;

public sealed interface ReflexDecision permits ReflexDecision.Allow, ReflexDecision.Override {
    record Allow() implements ReflexDecision {
    }

    record Override(
        ReflexAction action,
        ReflexReason reason,
        BlockPos3i hazardPos,
        boolean suggestedDetour,
        RelativeVec3 escapeVector
    ) implements ReflexDecision {
        public Override {
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
