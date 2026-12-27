package dev.mine3d.spatial;

import java.util.Objects;

public sealed interface WorldEvent permits
    WorldEvent.AudioPing,
    WorldEvent.DamageTaken,
    WorldEvent.ChatMessage,
    WorldEvent.ReflexInterrupt,
    WorldEvent.SalienceEvent,
    WorldEvent.GoalCompleted,
    WorldEvent.BuildCompleted {

    record AudioPing(String soundId, String relativeDirection, double distance, long tick) implements WorldEvent {
        public AudioPing {
            Objects.requireNonNull(soundId, "soundId");
            Objects.requireNonNull(relativeDirection, "relativeDirection");
        }
    }

    record DamageTaken(String source, float amount, long tick) implements WorldEvent {
        public DamageTaken {
            Objects.requireNonNull(source, "source");
        }
    }

    record ChatMessage(String sender, String text, long tick, boolean isSelf) implements WorldEvent {
        public ChatMessage {
            Objects.requireNonNull(sender, "sender");
            Objects.requireNonNull(text, "text");
        }
    }

    record ReflexInterrupt(String reason, BlockPos3i pos, boolean suggestedDetour, long tick) implements WorldEvent {
        public ReflexInterrupt {
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(pos, "pos");
        }
    }

    record SalienceEvent(SalienceAlert alert) implements WorldEvent {
        public SalienceEvent {
            Objects.requireNonNull(alert, "alert");
        }
    }

    record GoalCompleted(String goalType, String summary, BlockPos3i finalPos, long tick) implements WorldEvent {
        public GoalCompleted {
            Objects.requireNonNull(goalType, "goalType");
            Objects.requireNonNull(summary, "summary");
            Objects.requireNonNull(finalPos, "finalPos");
        }
    }

    record BuildCompleted(
        String mode,
        String jobId,
        String blueprintId,
        int placedBlocks,
        int totalBlocks,
        int failedBlocks,
        boolean isUndo,
        BlockPos3i anchor,
        long tick
    ) implements WorldEvent {
        public BuildCompleted {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(jobId, "jobId");
            Objects.requireNonNull(blueprintId, "blueprintId");
            Objects.requireNonNull(anchor, "anchor");
        }
    }
}
