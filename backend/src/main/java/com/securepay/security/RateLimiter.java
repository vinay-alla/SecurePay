package com.securepay.security;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Fixed-window counters in memory. They count for one backend instance; several would need a shared store (Redis). */
@Component
public class RateLimiter {

    private static final int MAX_WINDOWS = 50_000;

    private record Window(long endsAt, int count) {
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public RateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Counts one request. False once more than limit arrived in the current window. A limit of 0 turns the check off. */
    public boolean allow(String key, int limit, long windowMillis) {
        if (limit <= 0) return true;
        long now = clock.millis();
        if (windows.size() > MAX_WINDOWS) windows.values().removeIf(w -> w.endsAt() <= now); // only finished windows
        Window w = windows.compute(key, (k, old) -> old == null || old.endsAt() <= now
                ? new Window((now / windowMillis + 1) * windowMillis, 1) : new Window(old.endsAt(), old.count() + 1));
        return w.count() <= limit;
    }

    /** Forget all counters (demo reset, tests). */
    public void reset() {
        windows.clear();
    }
}
