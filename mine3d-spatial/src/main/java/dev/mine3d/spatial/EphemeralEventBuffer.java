package dev.mine3d.spatial;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;

public final class EphemeralEventBuffer {
    private final int capacity;
    private final ArrayDeque<WorldEvent> events;

    public EphemeralEventBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be > 0, got " + capacity);
        }
        this.capacity = capacity;
        this.events = new ArrayDeque<>(capacity);
    }

    public int capacity() {
        return capacity;
    }

    public synchronized int size() {
        return events.size();
    }

    public synchronized void push(WorldEvent event) {
        Objects.requireNonNull(event, "event");
        if (events.size() == capacity) {
            events.removeFirst();
        }
        events.addLast(event);
    }

    public synchronized List<WorldEvent> drain() {
        List<WorldEvent> copy = List.copyOf(events);
        events.clear();
        return copy;
    }

    public synchronized List<WorldEvent> snapshot() {
        return List.copyOf(events);
    }
}
