package io.lolance.exchange.infrastructure.websocket;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Per-session serialized, bounded outbound dispatch for WebSocket sessions.
 *
 * <p>Design (overload-protection): each session owns an {@link ArrayBlockingQueue}
 * capped at {@link #MAX_QUEUE_SIZE} plus a single lazily-started virtual drainer
 * thread that is the only caller of {@code session.sendMessage} for that session.
 * {@link #offer} never blocks the caller: when the queue is full the session is
 * considered a slow consumer and is closed with close code 1013 (try-again-later)
 * instead of letting backpressure leak into the trading/broadcast thread. A failed
 * send likewise evicts the session. Eviction removes the queue entry and notifies
 * registered failure listeners so handler registries can purge dead sessions.
 *
 * <p>Thread-safety: concurrent offers to one session are serialized by the queue
 * (FIFO order of successful offers); sends for one session never overlap because
 * only its drainer sends.
 */
@Component
public class SessionMessageDispatcher {

    private static final Logger log = LoggerFactory.getLogger(SessionMessageDispatcher.class);

    /** Bounded backlog per session; overflow closes the slow session (drop-fast). */
    static final int MAX_QUEUE_SIZE = 256;

    private final ConcurrentHashMap<String, SessionQueue> queues = new ConcurrentHashMap<>();
    private final List<Consumer<WebSocketSession>> failureListeners = new CopyOnWriteArrayList<>();
    private final Counter overflowsTotal;
    private final Counter sendFailuresTotal;

    public SessionMessageDispatcher() {
        this(null);
    }

    @Autowired
    public SessionMessageDispatcher(MeterRegistry meterRegistry) {
        if (meterRegistry != null) {
            this.overflowsTotal = Counter.builder("websocket_dispatcher_overflows_total")
                    .description("Sessions closed due to a full outbound queue")
                    .register(meterRegistry);
            this.sendFailuresTotal = Counter.builder("websocket_dispatcher_send_failures_total")
                    .description("Sessions evicted due to a failed send")
                    .register(meterRegistry);
        } else {
            this.overflowsTotal = null;
            this.sendFailuresTotal = null;
        }
    }

    /** Registers a callback invoked once when a session is evicted (overflow/send failure/closed). */
    public void addFailureListener(Consumer<WebSocketSession> listener) {
        failureListeners.add(listener);
    }

    /**
     * Non-blocking enqueue. Returns {@code false} (and closes/evicts the session)
     * when the session is already closed or its queue is full.
     */
    public boolean offer(WebSocketSession session, TextMessage message) {
        if (session == null || message == null) {
            return false;
        }
        if (!session.isOpen()) {
            evict(session, queues.get(session.getId()), false);
            return false;
        }
        SessionQueue queue = queues.computeIfAbsent(session.getId(), id -> new SessionQueue(session));
        if (queue.closed.get()) {
            // Lost a race with eviction: drop rather than resurrect a dead entry.
            queues.remove(session.getId(), queue);
            return false;
        }
        boolean offered = queue.backlog.offer(message);
        if (!offered) {
            if (overflowsTotal != null) overflowsTotal.increment();
            log.warn("WebSocket outbound queue full for session {} (cap {}); closing slow consumer",
                    session.getId(), MAX_QUEUE_SIZE);
            evict(session, queue, true);
            return false;
        }
        queue.startDrainerIfNeeded();
        return true;
    }

    public boolean offer(WebSocketSession session, String json) {
        return offer(session, new TextMessage(json));
    }

    /** Removes the session's queue entry and stops its drainer. Does not close the session. */
    public void remove(WebSocketSession session) {
        if (session == null) return;
        SessionQueue queue = queues.remove(session.getId());
        if (queue != null) {
            queue.close();
        }
    }

    /** Test/observability hook: number of live queue entries. */
    int trackedSessions() {
        return queues.size();
    }

    boolean hasQueue(WebSocketSession session) {
        return queues.containsKey(session.getId());
    }

    private void evict(WebSocketSession session, SessionQueue queue, boolean closeSession) {
        if (queue != null) {
            queues.remove(session.getId(), queue);
            queue.close();
        } else {
            queues.remove(session.getId());
        }
        for (Consumer<WebSocketSession> listener : failureListeners) {
            try {
                listener.accept(session);
            } catch (RuntimeException e) {
                log.debug("Failure listener threw for session {}: {}", session.getId(), e.getMessage());
            }
        }
        if (closeSession) {
            try {
                // 1013 is the WebSocket "try again later" / service-overloaded code;
                // this Spring version exposes no named constant for it.
                session.close(new CloseStatus(1013, "Slow consumer"));
            } catch (IOException | RuntimeException e) {
                log.debug("Best-effort close failed for session {}: {}", session.getId(), e.getMessage());
            }
        }
    }

    private final class SessionQueue {
        private final WebSocketSession session;
        private final ArrayBlockingQueue<TextMessage> backlog = new ArrayBlockingQueue<>(MAX_QUEUE_SIZE);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean drainerStarted = new AtomicBoolean(false);
        private volatile Thread drainer;

        SessionQueue(WebSocketSession session) {
            this.session = session;
        }

        void startDrainerIfNeeded() {
            if (closed.get() || !drainerStarted.compareAndSet(false, true)) {
                return;
            }
            Thread t = Thread.ofVirtual()
                    .name("ws-dispatch-" + session.getId())
                    .unstarted(this::drainLoop);
            drainer = t;
            t.start();
        }

        void close() {
            if (closed.compareAndSet(false, true)) {
                Thread t = drainer;
                if (t != null) {
                    t.interrupt();
                }
            }
        }

        private void drainLoop() {
            try {
                while (!closed.get()) {
                    TextMessage message;
                    try {
                        message = backlog.take();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    if (closed.get()) {
                        break;
                    }
                    if (!session.isOpen()) {
                        evict(session, this, false);
                        break;
                    }
                    try {
                        session.sendMessage(message);
                    } catch (IOException | RuntimeException e) {
                        if (sendFailuresTotal != null) sendFailuresTotal.increment();
                        log.debug("WebSocket send failed for session {}: {}; evicting", session.getId(), e.getMessage());
                        evict(session, this, true);
                        break;
                    }
                }
            } finally {
                drainerStarted.set(false);
            }
        }
    }
}
