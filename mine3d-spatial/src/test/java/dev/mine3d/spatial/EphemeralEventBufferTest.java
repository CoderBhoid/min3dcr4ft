package dev.mine3d.spatial;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EphemeralEventBufferTest {
    @Test
    void enforcesCapacityAndPreservesFifoOrder() {
        EphemeralEventBuffer buffer = new EphemeralEventBuffer(3);
        WorldEvent e1 = new WorldEvent.ChatMessage("a", "1", 1L, false);
        WorldEvent e2 = new WorldEvent.ChatMessage("a", "2", 2L, false);
        WorldEvent e3 = new WorldEvent.ChatMessage("a", "3", 3L, false);
        WorldEvent e4 = new WorldEvent.ChatMessage("a", "4", 4L, false);

        buffer.push(e1);
        buffer.push(e2);
        buffer.push(e3);
        buffer.push(e4);

        assertEquals(3, buffer.capacity());
        assertEquals(3, buffer.size());
        assertEquals(List.of(e2, e3, e4), buffer.snapshot());
        assertEquals(List.of(e2, e3, e4), buffer.drain());
        assertEquals(0, buffer.size());
        assertTrue(buffer.snapshot().isEmpty());
    }

    @Test
    void rejectsInvalidCapacityAndNullEvents() {
        assertThrows(IllegalArgumentException.class, () -> new EphemeralEventBuffer(0));
        EphemeralEventBuffer buffer = new EphemeralEventBuffer(2);
        assertThrows(NullPointerException.class, () -> buffer.push(null));
    }

    @Test
    void remainsBoundedAndThreadSafeUnderConcurrentPushes() throws Exception {
        int capacity = 32;
        int threads = 4;
        int perThread = 250;
        EphemeralEventBuffer buffer = new EphemeralEventBuffer(capacity);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch done = new CountDownLatch(threads);
        try {
            for (int t = 0; t < threads; t++) {
                int id = t;
                pool.submit(() -> {
                    try {
                        for (int i = 0; i < perThread; i++) {
                            buffer.push(new WorldEvent.AudioPing("step", "front", i, id * 1000L + i));
                        }
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertTrue(done.await(10, TimeUnit.SECONDS));
            List<WorldEvent> drained = new ArrayList<>(buffer.drain());
            assertEquals(capacity, drained.size());
            assertEquals(0, buffer.size());
        } finally {
            pool.shutdownNow();
        }
    }
}
