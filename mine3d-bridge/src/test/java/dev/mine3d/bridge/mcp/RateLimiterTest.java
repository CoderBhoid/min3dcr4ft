package dev.mine3d.bridge.mcp;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimiterTest {
    @Test
    void enforcesSlidingOneSecondWindowWithFakeClock() {
        AtomicLong now = new AtomicLong(1_000_000_000L);
        RateLimiter limiter = new RateLimiter(3, now::get);

        assertTrue(limiter.tryAcquire());
        now.addAndGet(100_000_000L);
        assertTrue(limiter.tryAcquire());
        now.addAndGet(100_000_000L);
        assertTrue(limiter.tryAcquire());

        assertFalse(limiter.tryAcquire());

        now.addAndGet(799_999_999L);
        assertFalse(limiter.tryAcquire());

        now.addAndGet(1L);
        assertTrue(limiter.tryAcquire());
        assertFalse(limiter.tryAcquire());

        now.addAndGet(100_000_000L);
        assertTrue(limiter.tryAcquire());
    }

    @Test
    void rejectsNonPositiveLimit() {
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(0));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(-5));
    }
}
