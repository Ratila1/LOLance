package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.api.dto.ExchangeDtos;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class TradesWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(TradesWebSocketHandler.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final TradeBroadcastPublisher publisher;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    public TradesWebSocketHandler(TradeBroadcastPublisher publisher) {
        this.publisher = publisher;
    }

    @PostConstruct
    void register() {
        publisher.registerTrades(this);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String ticker = getTickerFromSession(session);
        if (ticker == null) {
            session.close(CloseStatus.BAD_DATA.withReason("Missing ticker"));
            return;
        }
        sessions.add(session);
        log.debug("Trades WebSocket connected for ticker {}: {}", ticker, session.getId());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
        log.debug("Trades WebSocket disconnected: {}", session.getId());
    }

    public void broadcastTrade(String targetTicker, ExchangeDtos.TradeResponse trade) {
        String json;
        try {
            json = MAPPER.writeValueAsString(trade);
        } catch (Exception e) {
            log.error("Failed to serialize trade", e);
            return;
        }

        TextMessage textMessage = new TextMessage(json);
        for (WebSocketSession session : sessions) {
            String st = getTickerFromSession(session);
            if (session.isOpen() && st != null && st.equals(targetTicker)) {
                try {
                    session.sendMessage(textMessage);
                } catch (IOException e) {
                    log.debug("Failed to send trade to {}: {}", session.getId(), e.getMessage());
                }
            }
        }
    }

    private String getTickerFromSession(WebSocketSession session) {
        var uri = session.getUri();
        if (uri == null) return null;
        String path = uri.getPath();
        // Path format: /ws/trades/{ticker}
        String[] parts = path.split("/");
        if (parts.length >= 4) {
            return parts[3];
        }
        return null;
    }
}