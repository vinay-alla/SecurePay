package com.securepay.config;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanIterator;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * What several servers share through Redis: counters (rate limits) and messages (live updates). Optional: without
 * REDIS_URL nothing here connects anywhere and callers use their own memory.
 * <p>
 * Redis is never needed for a payment. If it is slow or gone, a call gives up after {@value #WAIT_MILLIS} ms, the next
 * {@value #PAUSE_MILLIS} ms skip it entirely, and each server carries on alone until it is back.
 */
@Component
public class SharedRedis {

    private static final Logger log = LoggerFactory.getLogger(SharedRedis.class);
    private static final String PREFIX = "securepay:";
    private static final String CHANNEL = PREFIX + "live";
    private static final long WAIT_MILLIS = 300;
    private static final long PAUSE_MILLIS = 5_000;
    /** Count and expiry in one step, so a counter can never be left behind without an expiry. */
    private static final String COUNT = "local n = redis.call('INCR', KEYS[1]) "
            + "if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end return n";

    private final RedisClient client;
    private final List<Consumer<String>> listeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> gapListeners = new CopyOnWriteArrayList<>();
    private volatile StatefulRedisConnection<String, String> commands;
    private volatile StatefulRedisPubSubConnection<String, String> subscription;
    private volatile long skipUntil = System.nanoTime();
    private volatile boolean stopping;

    public SharedRedis(SecurePayProperties props) {
        if (props.redisUrl().isBlank()) {
            client = null;
            return;
        }
        RedisURI uri = RedisURI.create(props.redisUrl().trim());
        uri.setTimeout(Duration.ofSeconds(2));
        client = RedisClient.create(uri);
        // Refuse at once while disconnected instead of queueing requests; the client reconnects by itself.
        client.setOptions(ClientOptions.builder()
                .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofSeconds(5)).build())
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).build());
        Thread.ofVirtual().name("redis-connect").start(this::connect);
    }

    /** The first connection, retried in the background, so an unreachable Redis cannot stop the server from starting. */
    private void connect() {
        boolean warned = false;
        while (!stopping) {
            StatefulRedisPubSubConnection<String, String> sub = null;
            try {
                if (commands == null) commands = client.connect();
                sub = client.connectPubSub();
                sub.addListener(new Incoming());
                sub.sync().subscribe(CHANNEL);
                subscription = sub;
                log.info("Connected to Redis: rate limits and live updates are shared between servers");
                return;
            } catch (RuntimeException e) {
                // Left open, it could still subscribe later and deliver every message a second time.
                if (sub != null) sub.closeAsync();
                if (!warned) log.warn("Redis is not reachable; this server works alone until it is ({})", e.toString());
                warned = true;
                try {
                    Thread.sleep(PAUSE_MILLIS);
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }

    /** Adds one to a counter shared by all servers and returns it; empty when Redis cannot answer right now. */
    public OptionalLong count(String key, long expiresInMillis) {
        StatefulRedisConnection<String, String> redis = commands;
        if (redis == null || System.nanoTime() - skipUntil < 0) return OptionalLong.empty();
        try {
            Long n = redis.async().<Long>eval(COUNT, ScriptOutputType.INTEGER, new String[]{counter(key)},
                    Long.toString(expiresInMillis)).get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
            return OptionalLong.of(n);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return OptionalLong.empty();
        } catch (Exception e) {
            skipUntil = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PAUSE_MILLIS);
            log.warn("Redis did not answer; counting on this server alone for {} s ({})", PAUSE_MILLIS / 1000, e.toString());
            return OptionalLong.empty();
        }
    }

    /** Forgets all shared counters (demo reset). */
    public void clearCounters() {
        StatefulRedisConnection<String, String> redis = commands;
        if (redis == null) return;
        try {
            List<String> keys = new ArrayList<>();
            ScanIterator.scan(redis.sync(), ScanArgs.Builder.matches(counter("*")).limit(500)).forEachRemaining(keys::add);
            if (!keys.isEmpty()) redis.sync().unlink(keys.toArray(String[]::new));
        } catch (RuntimeException e) {
            log.warn("Shared counters were not cleared: {}", e.toString());
        }
    }

    /** Sends a message to every server, this one included, without waiting. Lost if Redis is away. */
    public void publish(String message) {
        StatefulRedisConnection<String, String> redis = commands;
        if (redis == null) return;
        try {
            redis.async().publish(CHANNEL, message).exceptionally(e -> {
                log.debug("Live update not shared: {}", e.toString());
                return null;
            });
        } catch (RuntimeException e) {
            log.debug("Live update not shared: {}", e.toString());
        }
    }

    /** @param onGap called when the subscription is back after an interruption, so messages may have been missed */
    public void subscribe(Consumer<String> onMessage, Runnable onGap) {
        listeners.add(onMessage);
        gapListeners.add(onGap);
    }

    private static String counter(String key) {
        return PREFIX + "count:" + key;
    }

    @PreDestroy
    void stop() {
        stopping = true;
        if (client != null) client.shutdown(Duration.ZERO, Duration.ofSeconds(2));
    }

    private final class Incoming extends RedisPubSubAdapter<String, String> {
        private boolean before;

        @Override
        public void message(String channel, String message) {
            listeners.forEach(l -> l.accept(message));
        }

        @Override
        public void subscribed(String channel, long count) {
            if (before) gapListeners.forEach(Runnable::run);
            before = true;
        }
    }
}
