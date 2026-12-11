package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket-хендлер личных уведомлений игрока по его заявкам.
 * Сессии хранятся в статическом реестре, чтобы издатель вне контекста сессии
 * мог доставить обновление конкретному игроку.
 */
@Component
public class UserOrdersWebSocketHandler extends TextWebSocketHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<UUID, Set<WebSocketSession>> USER_SESSIONS = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        Object principal = session.getAttributes().get("principal");
        if (!(principal instanceof PlayerPrincipal p)) {
            session.close(CloseStatus.NOT_ACCEPTABLE.withReason("Authentication required"));
            return;
        }
        USER_SESSIONS.computeIfAbsent(p.playerId(), k -> ConcurrentHashMap.newKeySet()).add(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Object principal = session.getAttributes().get("principal");
        if (principal instanceof PlayerPrincipal p) {
            Set<WebSocketSession> sessions = USER_SESSIONS.get(p.playerId());
            if (sessions != null) {
                sessions.remove(session);
                if (sessions.isEmpty()) {
                    USER_SESSIONS.remove(p.playerId());
                }
            }
        }
    }

    static void broadcastOrderUpdate(UUID playerId, ExchangeDtos.OrderResponse order) {
        Set<WebSocketSession> sessions = USER_SESSIONS.get(playerId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        String json;
        try {
            json = MAPPER.writeValueAsString(order);
        } catch (Exception e) {
            return;
        }
        TextMessage textMessage = new TextMessage(json);
        for (WebSocketSession session : sessions) {
            if (session.isOpen()) {
                try {
                    session.sendMessage(textMessage);
                } catch (IOException ignored) {
                }
            }
        }
    }
}
