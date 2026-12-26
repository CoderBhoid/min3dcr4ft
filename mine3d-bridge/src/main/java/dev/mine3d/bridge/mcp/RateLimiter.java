package dev.mine3d.bridge.mcp;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.LongSupplier;

public final class RateLimiter {
    private static final long WINDOW_NANOS = 1_000_000_000L;

    private final int maxRequestsPerSecond;
    private final LongSupplier nanoClock;
    private final ArrayDeque<Long> timestamps;

    public RateLimiter(int maxRequestsPerSecond) {
        this(maxRequestsPerSecond, System::nanoTime);
    }

    public RateLimiter(int maxRequestsPerSecond, LongSupplier nanoClock) {
        if (maxRequestsPerSecond <= 0) {
            throw new IllegalArgumentException("maxRequestsPerSecond must be > 0");
        }
        this.maxRequestsPerSecond = maxRequestsPerSecond;
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        this.timestamps = new ArrayDeque<>(maxRequestsPerSecond);
    }

    public synchronized boolean tryAcquire() {
        long now = nanoClock.getAsLong();
        long cutoff = now - WINDOW_NANOS;
        while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
            timestamps.removeFirst();
        }
        if (timestamps.size() >= maxRequestsPerSecond) {
            return false;
        }
        timestamps.addLast(now);
        return true;
    }
}
