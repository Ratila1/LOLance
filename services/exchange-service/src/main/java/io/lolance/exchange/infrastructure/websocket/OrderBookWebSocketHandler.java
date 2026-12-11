package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.application.core.TradingService;
import com.fasterxml.jackson.databind.ObjectMapper;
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

/**
 * WebSocket-хендлер стакана по тикеру. Тикер берётся из пути сессии.
 * Регистрируется в {@link TradeBroadcastPublisher} для рассылки обновлений.
 */
@Component
public class OrderBookWebSocketHandler extends TextWebSocketHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(OrderBookWebSocketHandler.class);

    private final TradingService tradingService;
    private final TradeBroadcastPublisher publisher;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    public OrderBookWebSocketHandler(TradingService tradingService, TradeBroadcastPublisher publisher) {
        this.tradingService = tradingService;
        this.publisher = publisher;
    }

    @jakarta.annotation.PostConstruct
    void register() {
        publisher.registerOrderBook(this);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String ticker = getTickerFromSession(session);
        if (ticker == null) {
            session.close(CloseStatus.BAD_DATA.withReason("Missing ticker"));
            return;
        }
        sessions.add(session);
        log.debug("OrderBook WebSocket connected for ticker {}: {}", ticker, session.getId());
        
        // Send initial snapshot
        sendOrderBookSnapshot(session, ticker);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
        log.debug("OrderBook WebSocket disconnected: {}", session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // Client can send {"type": "subscribe", "depth": 20} to change depth
        try {
            var node = MAPPER.readTree(message.getPayload());
            if ("subscribe".equals(node.get("type").asText())) {
                int depth = node.has("depth") ? node.get("depth").asInt(20) : 20;
                session.getAttributes().put("depth", Math.min(Math.max(depth, 1), 100));
            }
        } catch (IOException e) {
            log.debug("Invalid WebSocket message: {}", e.getMessage());
        }
    }

    public void broadcastOrderBookUpdate(String targetTicker, ExchangeDtos.OrderBookResponse orderBook) {
        String json;
        try {
            json = MAPPER.writeValueAsString(orderBook);
        } catch (Exception e) {
            log.error("Failed to serialize order book", e);
            return;
        }

        TextMessage textMessage = new TextMessage(json);
        for (WebSocketSession session : sessions) {
            String st = getTickerFromSession(session);
            if (session.isOpen() && st != null && st.equals(targetTicker)) {
                Integer depth = (Integer) session.getAttributes().get("depth");
                if (depth != null) {
                    // Filter to requested depth
                    var filtered = new ExchangeDtos.OrderBookResponse(
                            orderBook.ticker(),
                            orderBook.lastPriceMinor(),
                            orderBook.bids().stream().limit(depth).toList(),
                            orderBook.asks().stream().limit(depth).toList(),
                            orderBook.asOf()
                    );
                    try {
                        session.sendMessage(new TextMessage(MAPPER.writeValueAsString(filtered)));
                    } catch (IOException e) {
                        log.debug("Failed to send order book update to {}: {}", session.getId(), e.getMessage());
                    }
                } else {
                    try {
                        session.sendMessage(textMessage);
                    } catch (IOException e) {
                        log.debug("Failed to send order book update to {}: {}", session.getId(), e.getMessage());
                    }
                }
            }
        }
    }

    private void sendOrderBookSnapshot(WebSocketSession session, String ticker) {
        if (tradingService == null) return;
        try {
            int depth = (Integer) session.getAttributes().getOrDefault("depth", 20);
            ExchangeDtos.OrderBookResponse orderBook = tradingService.getOrderBook(ticker, depth);
            String json = MAPPER.writeValueAsString(orderBook);
            session.sendMessage(new TextMessage(json));
        } catch (Exception e) {
            log.error("Failed to send order book snapshot", e);
        }
    }

    private String getTickerFromSession(WebSocketSession session) {
        var uri = session.getUri();
        if (uri == null) return null;
        String path = uri.getPath();
        // Path format: /ws/orderbook/{ticker}
        String[] parts = path.split("/");
        if (parts.length >= 4) {
            return parts[3];
        }
        return null;
    }
}