package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserOrdersWebSocketHandlerTest {

    @Test
    void concurrentAddRemoveLeavesNoOrphanEmptySets() throws Exception {
        var handler = new UserOrdersWebSocketHandler(new SessionMessageDispatcher());
        UUID playerId = UUID.randomUUID();
        int threads = 8;
        int perThread = 100;
        var start = new CountDownLatch(1);
        var exec = Executors.newFixedThreadPool(threads);
        for (int t = 0; t < threads; t++) {
            exec.submit(() -> {
                start.await();
                for (int i = 0; i < perThread; i++) {
                    var s = sessionFor(playerId);
                    handler.afterConnectionEstablished(s);
                    handler.afterConnectionClosed(s, null);
                }
                return null;
            });
        }
        start.countDown();
        exec.shutdown();
        assertThat(exec.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        assertThat(handler.trackedPlayers()).isZero();
        assertThat(handler.hasSessionsFor(playerId)).isFalse();
    }

    @Test
    void purgeOfOneSessionKeepsSiblingSessions() throws Exception {
        var handler = new UserOrdersWebSocketHandler(new SessionMessageDispatcher());
        UUID playerId = UUID.randomUUID();
        var a = sessionFor(playerId);
        var b = sessionFor(playerId);
        handler.afterConnectionEstablished(a);
        handler.afterConnectionEstablished(b);
        handler.afterConnectionClosed(a, null);
        assertThat(handler.hasSessionsFor(playerId)).isTrue();
        assertThat(handler.trackedPlayers()).isEqualTo(1);
        handler.afterConnectionClosed(b, null);
        assertThat(handler.trackedPlayers()).isZero();
    }

    private WebSocketSession sessionFor(UUID playerId) {
        var s = mock(WebSocketSession.class);
        java.util.Map<String, Object> attrs = new ConcurrentHashMap<>();
        attrs.put("principal", new PlayerPrincipal(playerId, "u@example.com", "HUMAN", "U"));
        when(s.getAttributes()).thenReturn(attrs);
        when(s.getId()).thenReturn(UUID.randomUUID().toString());
        when(s.isOpen()).thenReturn(true);
        return s;
    }
}
