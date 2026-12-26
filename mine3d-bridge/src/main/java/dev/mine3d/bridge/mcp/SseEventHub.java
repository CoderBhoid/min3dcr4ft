package dev.mine3d.bridge.mcp;

import com.google.gson.Gson;
import dev.mine3d.spatial.WorldEvent;
import dev.mine3d.spatial.json.SpatialJson;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SseEventHub {
    private static final String CLOSE_SENTINEL = "";

    private final int maxQueuePerClient;
    private final Gson gson = SpatialJson.createGson();
    private final CopyOnWriteArraySet<Subscription> subscribers = new CopyOnWriteArraySet<>();

    public SseEventHub(int maxQueuePerClient) {
        if (maxQueuePerClient <= 0) {
            throw new IllegalArgumentException("maxQueuePerClient must be > 0");
        }
        this.maxQueuePerClient = maxQueuePerClient;
    }

    public void publish(WorldEvent event) {
        Objects.requireNonNull(event, "event");
        if (subscribers.isEmpty()) {
            return;
        }
        String json = gson.toJson(event, WorldEvent.class);
        for (Subscription subscription : subscribers) {
            subscription.enqueue(json);
        }
    }

    public Subscription subscribe() {
        Subscription subscription = new Subscription(this, maxQueuePerClient);
        subscribers.add(subscription);
        return subscription;
    }

    public void closeAll() {
        for (Subscription subscription : subscribers) {
            subscription.close();
        }
    }

    public int subscriberCount() {
        return subscribers.size();
    }

    private void remove(Subscription subscription) {
        subscribers.remove(subscription);
    }

    public static final class Subscription implements AutoCloseable {
        private final SseEventHub hub;
        private final ArrayBlockingQueue<String> queue;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private Subscription(SseEventHub hub, int capacity) {
            this.hub = hub;
            this.queue = new ArrayBlockingQueue<>(capacity);
        }

        private void enqueue(String payload) {
            if (closed.get()) {
                return;
            }
            while (!closed.get() && !queue.offer(payload)) {
                queue.poll();
            }
        }

        public String poll(long timeout, TimeUnit unit) throws InterruptedException {
            if (closed.get()) {
                return null;
            }
            String value = queue.poll(timeout, unit);
            if (closed.get() || value == null || value.isEmpty()) {
                return null;
            }
            return value;
        }

        public boolean isClosed() {
            return closed.get();
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                hub.remove(this);
                queue.clear();
                queue.offer(CLOSE_SENTINEL);
            }
        }
    }
}
