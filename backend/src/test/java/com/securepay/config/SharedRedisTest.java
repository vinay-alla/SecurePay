package com.securepay.config;

import com.securepay.security.RateLimiter;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Redis is optional: not configured or not reachable, the server starts at once and limits in its own memory. */
class SharedRedisTest {

    private static void limitsInMemoryWith(String url) {
        SecurePayProperties props = Mockito.mock(SecurePayProperties.class);
        Mockito.when(props.redisUrl()).thenReturn(url);
        long started = System.nanoTime();
        SharedRedis redis = new SharedRedis(props);
        try {
            RateLimiter limiter = new RateLimiter(Clock.systemUTC(), redis);
            assertThat(redis.count("k", 1000)).isEmpty();
            assertThat(limiter.allow("k", 1, 3_600_000)).isTrue();
            assertThat(limiter.allow("k", 1, 3_600_000)).isFalse();
            redis.publish("nobody hears this");
            limiter.reset();
            assertThat(limiter.allow("k", 1, 3_600_000)).isTrue();
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        } finally {
            redis.stop();
        }
    }

    @Test
    void withoutRedis() {
        limitsInMemoryWith("");
    }

    @Test
    void withARedisThatIsNotThere() {
        limitsInMemoryWith("redis://127.0.0.1:1");
    }
}
