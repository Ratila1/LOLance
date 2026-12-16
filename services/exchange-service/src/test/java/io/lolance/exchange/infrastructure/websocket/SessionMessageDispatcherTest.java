package io.lolance.exchange.infrastructure.websocket;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionMessageDispatcherTest {

    @Test
    void slowSessionDoesNotBlockOfferOrDeliveryToOtherSessions() throws Exception {
        var dispatcher = new SessionMessageDispatcher();
        var slow = session("slow");
        var fast = session("fast");
        var slowEntered = new CountDownLatch(1);
        var slowRelease = new CountDownLatch(1);
        List<String> slowReceived = new CopyOnWriteArrayList<>();
        List<String> fastReceived = new CopyOnWriteArrayList<>();
        var fastReceivedLatch = new CountDownLatch(3);

        doAnswer(inv -> {
            slowEntered.countDown();
            slowRelease.await(5, TimeUnit.SECONDS);
            slowReceived.add(payload(inv));
            return null;
        }).when(slow).sendMessage(any(WebSocketMessage.class));
        doAnswer(inv -> {
            fastReceived.add(payload(inv));
            fastReceivedLatch.countDown();
            return null;
        }).when(fast).sendMessage(any(WebSocketMessage.class));

        assertThat(dispatcher.offer(slow, "s1")).isTrue();
        assertThat(slowEntered.await(5, TimeUnit.SECONDS)).isTrue();

        // offer() to the blocked session and delivery to the fast one must not wait on it.
        assertThat(dispatcher.offer(slow, "s2")).isTrue();
        assertThat(dispatcher.offer(fast, "f1")).isTrue();
        assertThat(dispatcher.offer(fast, "f2")).isTrue();
        assertThat(dispatcher.offer(fast, "f3")).isTrue();
        assertThat(fastReceivedLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(fastReceived).containsExactly("f1", "f2", "f3");
        assertThat(slowReceived).isEmpty();

        // Unblocked: queued messages drain in FIFO order.
        slowRelease.countDown();
        awaitCondition(() -> slowReceived.size() == 2);
        assertThat(slowReceived).containsExactly("s1", "s2");
        dispatcher.remove(slow);
        dispatcher.remove(fast);
    }

    @Test
    void overflowClosesSessionAndRemovesEntry() throws Exception {
        var dispatcher = new SessionMessageDispatcher();
        var slow = session("slow");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(inv -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(slow).sendMessage(any(WebSocketMessage.class));

        assertThat(dispatcher.offer(slow, "m0")).isTrue(); // taken by drainer, blocks in send
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        for (int i = 0; i < SessionMessageDispatcher.MAX_QUEUE_SIZE; i++) {
            assertThat(dispatcher.offer(slow, "m" + i)).isTrue();
        }
        // Queue is full: the caller must not block; the slow session is closed and evicted.
        assertThat(dispatcher.offer(slow, "one-too-many")).isFalse();
        verify(slow).close(any(CloseStatus.class));
        assertThat(dispatcher.hasQueue(slow)).isFalse();
        assertThat(dispatcher.trackedSessions()).isZero();
        release.countDown();
    }

    @Test
    void sendIOExceptionEvictsSessionWithoutPropagating() throws Exception {
        var dispatcher = new SessionMessageDispatcher();
        var failing = session("failing");
        var evicted = new CountDownLatch(1);
        var closed = new CountDownLatch(1);
        dispatcher.addFailureListener(s -> evicted.countDown());
        doAnswer(inv -> {
            throw new IOException("broken pipe");
        }).when(failing).sendMessage(any(WebSocketMessage.class));
        doAnswer(inv -> {
            closed.countDown();
            return null;
        }).when(failing).close(any(CloseStatus.class));

        assertThat(dispatcher.offer(failing, "hello")).isTrue(); // must not throw here
        assertThat(evicted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(closed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(dispatcher.hasQueue(failing)).isFalse();
        verify(failing).close(any(CloseStatus.class));
    }

    @Test
    void concurrentOffersToSameSessionAreSerialized() throws Exception {
        var dispatcher = new SessionMessageDispatcher();
        var session = session("busy");
        int total = 200;
        var received = new CountDownLatch(total);
        var inSend = new AtomicInteger();
        var maxConcurrent = new AtomicInteger();
        doAnswer(inv -> {
            int now = inSend.incrementAndGet();
            maxConcurrent.accumulateAndGet(now, Math::max);
            try {
                // Widen any race window: a second concurrent send would be caught.
                Thread.sleep(1);
                return null;
            } finally {
                inSend.decrementAndGet();
                received.countDown();
            }
        }).when(session).sendMessage(any(WebSocketMessage.class));

        var exec = Executors.newFixedThreadPool(4);
        try {
            for (int t = 0; t < 4; t++) {
                int base = t * 50;
                exec.submit(() -> {
                    for (int i = 0; i < 50; i++) {
                        dispatcher.offer(session, "t" + base + "-" + i);
                    }
                    return null;
                });
            }
        } finally {
            exec.shutdown();
        }
        assertThat(received.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(maxConcurrent.get()).isEqualTo(1);
        dispatcher.remove(session);
    }

    @Test
    void offerToClosedSessionIsDroppedAndNotTracked() {
        var dispatcher = new SessionMessageDispatcher();
        var closed = session("closed");
        when(closed.isOpen()).thenReturn(false);
        assertThat(dispatcher.offer(closed, "x")).isFalse();
        assertThat(dispatcher.hasQueue(closed)).isFalse();
    }

    private WebSocketSession session(String id) {
        var s = mock(WebSocketSession.class);
        when(s.getId()).thenReturn(id);
        when(s.isOpen()).thenReturn(true);
        when(s.getAttributes()).thenReturn(new ConcurrentHashMap<>());
        return s;
    }

    private String payload(Object inv) {
        Object arg = ((org.mockito.invocation.InvocationOnMock) inv).getArgument(0);
        return arg instanceof TextMessage tm ? tm.getPayload() : String.valueOf(arg);
    }

    private void awaitCondition(java.util.function.BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(5);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
