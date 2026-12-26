package dev.mine3d.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

public final class ClientCommandQueue {
    public static final int DEFAULT_CAPACITY = 64;

    private final Object lock = new Object();
    private final ArrayBlockingQueue<QueuedTask<?>> queue;
    private boolean accepting;

    public ClientCommandQueue() {
        this(DEFAULT_CAPACITY);
    }

    public ClientCommandQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be > 0");
        }
        this.queue = new ArrayBlockingQueue<>(capacity);
    }

    public void setAccepting(boolean accepting) {
        synchronized (lock) {
            this.accepting = accepting;
        }
    }

    public <T> CompletableFuture<T> submit(Supplier<T> task) {
        Objects.requireNonNull(task, "task");
        CompletableFuture<T> future = new CompletableFuture<>();
        synchronized (lock) {
            if (!accepting) {
                future.completeExceptionally(new IllegalStateException("Disconnected from world"));
                return future;
            }
            if (!queue.offer(new QueuedTask<>(task, future))) {
                future.completeExceptionally(new IllegalStateException("Client command queue is full"));
                return future;
            }
        }
        return future;
    }

    public int drain(int maxPerTick) {
        if (maxPerTick <= 0) {
            return 0;
        }
        List<QueuedTask<?>> batch = new ArrayList<>(Math.min(maxPerTick, queue.remainingCapacity() + queue.size()));
        synchronized (lock) {
            for (int i = 0; i < maxPerTick; i++) {
                QueuedTask<?> next = queue.poll();
                if (next == null) {
                    break;
                }
                batch.add(next);
            }
        }
        for (QueuedTask<?> task : batch) {
            task.run();
        }
        return batch.size();
    }

    public void failAllPending(String reason) {
        String message = (reason == null || reason.isBlank()) ? "Disconnected from world" : reason;
        List<QueuedTask<?>> pending = new ArrayList<>();
        synchronized (lock) {
            accepting = false;
            queue.drainTo(pending);
        }
        IllegalStateException error = new IllegalStateException(message);
        for (QueuedTask<?> task : pending) {
            task.fail(error);
        }
    }

    public int pendingCount() {
        synchronized (lock) {
            return queue.size();
        }
    }

    private record QueuedTask<T>(Supplier<T> task, CompletableFuture<T> future) {
        void run() {
            if (future.isDone()) {
                return;
            }
            try {
                future.complete(task.get());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        }

        void fail(Throwable error) {
            future.completeExceptionally(error);
        }
    }
}
