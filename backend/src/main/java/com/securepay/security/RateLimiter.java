package com.securepay.security;

import com.securepay.config.SharedRedis;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed-window counters: in Redis when REDIS_URL is set, so all servers count together, otherwise in memory. If Redis
 * stops answering, each server limits on its own numbers until it is back.
 */
@Component
public class RateLimiter {

    private static final int MAX_WINDOWS = 50_000;

    private record Window(long endsAt, int count) {
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;
    private final SharedRedis redis;

    public RateLimiter(Clock clock, SharedRedis redis) {
        this.redis = redis;
        this.clock = clock;
    }

    /** Counts one request. False once more than limit arrived in the current window. A limit of 0 turns the check off. */
    public boolean allow(String key, int limit, long windowMillis) {
        if (limit <= 0) return true;
        long now = clock.millis();
        // The window is part of the key; the extra minute covers servers whose clocks differ a little.
        OptionalLong shared = redis.count(key + ":" + windowMillis + ":" + now / windowMillis, windowMillis + 60_000);
        if (shared.isPresent()) return shared.getAsLong() <= limit;
        if (windows.size() > MAX_WINDOWS) windows.values().removeIf(w -> w.endsAt() <= now); // only finished windows
        Window w = windows.compute(key, (k, old) -> old == null || old.endsAt() <= now
                ? new Window((now / windowMillis + 1) * windowMillis, 1) : new Window(old.endsAt(), old.count() + 1));
        return w.count() <= limit;
    }

    /** Forget all counters (demo reset, tests). */
    public void reset() {
        windows.clear();
        redis.clearCounters();
    }
}
