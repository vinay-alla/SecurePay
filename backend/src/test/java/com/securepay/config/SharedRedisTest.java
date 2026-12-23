package com.securepay.config;

import com.securepay.security.RateLimiter;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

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

    /**
     * A Redis that never answers the first SUBSCRIBE. The attempt must be closed, not left open next to the second one:
     * two subscriptions would deliver every live update twice.
     */
    @Test
    void aSubscriptionThatGotNoAnswerIsClosedBeforeTheNextOne() throws Exception {
        AtomicInteger open = new AtomicInteger();
        AtomicInteger subscribed = new AtomicInteger();
        try (ServerSocket server = new ServerSocket(0)) {
            Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        Socket socket = server.accept();
                        Thread.ofVirtual().start(() -> answer(socket, open, subscribed));
                    }
                } catch (IOException closed) {
                    // end of the test
                }
            });
            SecurePayProperties props = Mockito.mock(SecurePayProperties.class);
            Mockito.when(props.redisUrl()).thenReturn("redis://127.0.0.1:" + server.getLocalPort());
            SharedRedis redis = new SharedRedis(props);
            try {
                await().atMost(Duration.ofSeconds(20)).until(() -> subscribed.get() == 2);
                await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(3)).until(() -> open.get() == 2); // commands + one subscription
            } finally {
                redis.stop();
            }
        }
    }

    private static void answer(Socket socket, AtomicInteger open, AtomicInteger subscribed) {
        open.incrementAndGet();
        try (socket; var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            var out = socket.getOutputStream();
            while (true) {
                String header = in.readLine();
                if (header == null) return;
                List<String> words = new ArrayList<>();
                for (int i = Integer.parseInt(header.substring(1)); i > 0; i--) {
                    in.readLine(); // length
                    words.add(in.readLine());
                }
                String reply = switch (words.getFirst().toUpperCase()) {
                    case "HELLO" -> "%1\r\n+proto\r\n:3\r\n";
                    case "SUBSCRIBE" -> subscribed.incrementAndGet() == 1 ? ""
                            : ">3\r\n+subscribe\r\n+" + words.get(1) + "\r\n:1\r\n";
                    default -> "+OK\r\n";
                };
                out.write(reply.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (IOException gone) {
            // closed by the client
        } finally {
            open.decrementAndGet();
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
