package dev.mine3d.body;

import java.util.List;
import java.util.Objects;

public record BodyTickResult(
    BodyIntent intent,
    BodyStatusInfo status,
    List<BodyInterrupt> interrupts
) {
    public BodyTickResult {
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(interrupts, "interrupts");
        interrupts = List.copyOf(interrupts);
    }
}
