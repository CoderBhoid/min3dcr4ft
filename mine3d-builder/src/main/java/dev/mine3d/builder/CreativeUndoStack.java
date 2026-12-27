package dev.mine3d.builder;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;

public final class CreativeUndoStack {
    public static final int DEFAULT_MAX_ENTRIES = 10;

    private final int maxEntries;
    private final ArrayDeque<CreativeUndoEntry> entries = new ArrayDeque<>();

    public CreativeUndoStack() {
        this(DEFAULT_MAX_ENTRIES);
    }

    public CreativeUndoStack(int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be >= 1");
        }
        this.maxEntries = maxEntries;
    }

    public synchronized void push(CreativeUndoEntry entry) {
        Objects.requireNonNull(entry, "entry");
        if (entries.size() >= maxEntries) {
            entries.removeFirst();
        }
        entries.addLast(entry);
    }

    public synchronized Optional<CreativeUndoEntry> pop() {
        return entries.isEmpty() ? Optional.empty() : Optional.of(entries.removeLast());
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized void clear() {
        entries.clear();
    }
}
