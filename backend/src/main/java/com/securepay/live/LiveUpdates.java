package com.securepay.live;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.config.SharedRedis;
import com.securepay.dto.AlertDto;
import com.securepay.exception.ApiException;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Open live-update streams (Server-Sent Events) and the messages sent down them.
 * <p>
 * A message only says <em>what kind</em> of data changed ("transactions", "accounts", ...). The browser then
 * re-reads it through the normal API, so every permission check still applies and no balance or payment detail
 * travels on the stream. The one exception is a customer's own new alert, which is shown as a toast.
 * <p>
 * Each stream has its own queue and virtual thread, so a slow browser never delays a payment or other streams.
 * With REDIS_URL set, every message also goes to the other servers, which pass it to their own browsers. The browsers
 * on this server are told directly, so they never depend on Redis.
 */
@Component
public class LiveUpdates {

    private static final Logger log = LoggerFactory.getLogger(LiveUpdates.class);
    public static final int MAX_STREAMS = 500;
    public static final int MAX_STREAMS_PER_IP = 30;
    private static final int QUEUE_SIZE = 256;
    /** Keeps proxies from closing an idle stream, finds dead browsers, and re-checks the session. */
    private static final long HEARTBEAT_SECONDS = 20;

    public record Message(String topic, AlertDto alert) {
        private static final Message RECHECK = new Message("recheck", null);
    }

    /** What one server tells the others: userId null = all admins (or, for a re-check, everybody). */
    record Shared(String from, boolean recheck, Long userId, Message message) {
    }

    private final Set<Stream> streams = ConcurrentHashMap.newKeySet();
    private final String serverId = UUID.randomUUID().toString();
    private final SharedRedis redis;
    private final ObjectMapper json;
    private volatile boolean stopping;

    public LiveUpdates(MeterRegistry registry, SharedRedis redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
        // After an interruption messages may be missing: ending the streams makes each browser reconnect and reload.
        redis.subscribe(this::receive, () -> streams.forEach(Stream::close));
        Gauge.builder("securepay.live.streams", streams, Set::size)
                .description("Browsers currently connected for live updates").register(registry);
    }

    /** @param sessionValid asked at least every 20 seconds; the stream ends as soon as it answers false */
    public SseEmitter open(Long userId, boolean admin, String ip, BooleanSupplier sessionValid) {
        Stream stream = new Stream(userId, admin, ip, sessionValid);
        synchronized (this) {
            if (stopping || streams.size() >= MAX_STREAMS
                    || streams.stream().filter(s -> s.ip.equals(ip)).count() >= MAX_STREAMS_PER_IP) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Live updates are busy. The page still refreshes by itself.");
            }
            streams.add(stream);
        }
        stream.start();
        return stream.emitter;
    }

    public void toUser(Long userId, Message message) {
        send(new Shared(serverId, false, userId, message));
    }

    public void toAdmins(Message message) {
        send(new Shared(serverId, false, null, message));
    }

    /** The user changed (password, status, "sign out everywhere"): end their streams now if the session is no longer valid. */
    public void recheck(Long userId) {
        send(new Shared(serverId, true, userId, null));
    }

    public void recheckAll() {
        send(new Shared(serverId, true, null, null));
    }

    private void send(Shared s) {
        deliver(s);
        try {
            redis.publish(json.writeValueAsString(s));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e); // our own small records always serialise
        }
    }

    private void receive(String text) {
        try {
            Shared s = json.readValue(text, Shared.class);
            if (!serverId.equals(s.from())) deliver(s);
        } catch (JsonProcessingException e) {
            log.warn("Ignored a live update this version does not understand: {}", e.getOriginalMessage());
        }
    }

    private void deliver(Shared s) {
        Message message = s.recheck() ? Message.RECHECK : s.message();
        streams.stream().filter(x -> s.userId() == null ? s.recheck() || x.admin : x.userId.equals(s.userId()))
                .forEach(x -> x.offer(message));
    }

    public int count() {
        return streams.size();
    }

    /** Runs before the web server's graceful shutdown, which would otherwise wait for these endless requests. */
    @EventListener(ContextClosedEvent.class)
    public synchronized void stop() {
        stopping = true;
        streams.forEach(Stream::close);
    }

    private final class Stream {
        private final Long userId;
        private final boolean admin;
        private final String ip;
        private final BooleanSupplier sessionValid;
        private final SseEmitter emitter = new SseEmitter(0L); // no time limit: the session check ends it
        private final BlockingQueue<Message> queue = new ArrayBlockingQueue<>(QUEUE_SIZE);
        private final Thread writer = Thread.ofVirtual().name("live-updates").unstarted(this::write);
        private volatile boolean closed;

        Stream(Long userId, boolean admin, String ip, BooleanSupplier sessionValid) {
            this.userId = userId;
            this.admin = admin;
            this.ip = ip;
            this.sessionValid = sessionValid;
        }

        void start() {
            emitter.onCompletion(this::close);
            emitter.onError(e -> close());
            writer.start();
        }

        void offer(Message m) {
            // Too far behind: drop the stream. The browser reconnects and reloads everything, so nothing is missed.
            if (!queue.offer(m)) close();
        }

        void close() {
            closed = true;
            streams.remove(this);
            if (Thread.currentThread() != writer) writer.interrupt();
        }

        private void write() {
            try {
                emitter.send(SseEmitter.event().name("ready").data("{}"));
                long checked = System.nanoTime();
                while (!closed) {
                    Message m = queue.poll(HEARTBEAT_SECONDS, TimeUnit.SECONDS);
                    // By elapsed time, not only when idle: a busy stream must not outlive an expired token.
                    if (m == null || m == Message.RECHECK
                            || System.nanoTime() - checked > TimeUnit.SECONDS.toNanos(HEARTBEAT_SECONDS)) {
                        if (!sessionValid.getAsBoolean()) break;
                        checked = System.nanoTime();
                    }
                    if (m == null) emitter.send(SseEmitter.event().comment("keep-alive"));
                    else if (m != Message.RECHECK) emitter.send(SseEmitter.event().name("change").data(m));
                }
            } catch (Exception e) {
                // Browser closed, server stopping, or the session check failed: the browser reconnects if it is still there.
            } finally {
                close();
                emitter.complete();
            }
        }
    }
}
