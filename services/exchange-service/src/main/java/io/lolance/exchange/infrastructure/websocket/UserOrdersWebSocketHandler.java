package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import tools.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket-хендлер личных уведомлений игрока по его заявкам.
 * Сессии хранятся в реестре по игроку; add/remove выполняются одним атомарным
 * {@code compute}/{@code computeIfPresent}, чтобы пустой набор не мог
 * «осиротеть» сессию между проверкой пустоты и удалением записи.
 * Отправки идут через {@link SessionMessageDispatcher}; его failure-слушатель
 * вычищает мёртвые сессии из реестра.
 */
@Component
public class UserOrdersWebSocketHandler extends TextWebSocketHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SessionMessageDispatcher dispatcher;
    private final Map<UUID, Set<WebSocketSession>> userSessions = new ConcurrentHashMap<>();

    public UserOrdersWebSocketHandler(SessionMessageDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @PostConstruct
    void registerFailureListener() {
        dispatcher.addFailureListener(this::purgeSession);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        Object principal = session.getAttributes().get("principal");
        if (!(principal instanceof PlayerPrincipal p)) {
            session.close(CloseStatus.NOT_ACCEPTABLE.withReason("Authentication required"));
            return;
        }
        userSessions.computeIfAbsent(p.playerId(), k -> ConcurrentHashMap.newKeySet()).add(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        dispatcher.remove(session);
        purgeSession(session);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        dispatcher.remove(session);
        purgeSession(session);
    }

    /** Atomically removes the session from its player's set, dropping the entry when it becomes empty. */
    void purgeSession(WebSocketSession session) {
        Object principal = session.getAttributes().get("principal");
        if (principal instanceof PlayerPrincipal p) {
            removeSession(p.playerId(), session);
        } else {
            // Unknown owner (e.g. send failure before principal readable): scan.
            for (UUID playerId : userSessions.keySet()) {
                removeSession(playerId, session);
            }
        }
    }

    private void removeSession(UUID playerId, WebSocketSession session) {
        userSessions.computeIfPresent(playerId, (id, sessions) -> {
            sessions.remove(session);
            return sessions.isEmpty() ? null : sessions;
        });
    }

    public void broadcastOrderUpdate(UUID playerId, ExchangeDtos.OrderResponse order) {
        Set<WebSocketSession> sessions = userSessions.get(playerId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        String json;
        try {
            json = MAPPER.writeValueAsString(order);
        } catch (Exception e) {
            return;
        }
        for (WebSocketSession session : sessions) {
            if (session.isOpen()) {
                dispatcher.offer(session, json);
            } else {
                purgeSession(session);
            }
        }
    }

    /** Test/observability hooks. */
    boolean hasSessionsFor(UUID playerId) {
        Set<WebSocketSession> sessions = userSessions.get(playerId);
        return sessions != null && !sessions.isEmpty();
    }

    int trackedPlayers() {
        return userSessions.size();
    }
}
