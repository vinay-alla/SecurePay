package com.securepay.live;

import com.securepay.dto.AlertDto;
import com.securepay.exception.ApiException;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Set;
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
 * In memory, so it works for a single backend instance; several would need a broker such as Redis pub/sub.
 */
@Component
public class LiveUpdates {

    public static final int MAX_STREAMS = 500;
    public static final int MAX_STREAMS_PER_IP = 30;
    private static final int QUEUE_SIZE = 256;
    /** Keeps proxies from closing an idle stream, finds dead browsers, and re-checks the session. */
    private static final long HEARTBEAT_SECONDS = 20;

    public record Message(String topic, AlertDto alert) {
        private static final Message RECHECK = new Message("recheck", null);
    }

    private final Set<Stream> streams = ConcurrentHashMap.newKeySet();
    private volatile boolean stopping;

    public LiveUpdates(MeterRegistry registry) {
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
        streams.stream().filter(s -> s.userId.equals(userId)).forEach(s -> s.offer(message));
    }

    public void toAdmins(Message message) {
        streams.stream().filter(s -> s.admin).forEach(s -> s.offer(message));
    }

    /** The user changed (password, status, "sign out everywhere"): end their streams now if the session is no longer valid. */
    public void recheck(Long userId) {
        toUser(userId, Message.RECHECK);
    }

    public void recheckAll() {
        streams.forEach(s -> s.offer(Message.RECHECK));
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
