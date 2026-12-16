package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.application.core.TradingService;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket-хендлер стакана по тикеру. Тикер берётся из пути сессии.
 * Регистрируется в {@link TradeBroadcastPublisher} для рассылки обновлений.
 * Все отправки идут через {@link SessionMessageDispatcher} (bounded queue,
 * serialized per session) — медленный клиент не блокирует торговый поток.
 */
@Component
public class OrderBookWebSocketHandler extends TextWebSocketHandler {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(OrderBookWebSocketHandler.class);

    private final TradingService tradingService;
    private final TradeBroadcastPublisher publisher;
    private final SessionMessageDispatcher dispatcher;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    public OrderBookWebSocketHandler(TradingService tradingService, TradeBroadcastPublisher publisher,
                                     SessionMessageDispatcher dispatcher) {
        this.tradingService = tradingService;
        this.publisher = publisher;
        this.dispatcher = dispatcher;
    }

    @jakarta.annotation.PostConstruct
    void register() {
        publisher.registerOrderBook(this);
        dispatcher.addFailureListener(sessions::remove);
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

        // Send initial snapshot (enqueued before any later broadcast reaches
        // this session, preserving per-session ordering).
        sendOrderBookSnapshot(session, ticker);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
        dispatcher.remove(session);
        log.debug("OrderBook WebSocket disconnected: {}", session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        sessions.remove(session);
        dispatcher.remove(session);
        log.debug("OrderBook WebSocket transport error for {}: {}", session.getId(), exception.getMessage());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // Client can send {"type": "subscribe", "depth": 20} to change depth
        try {
            var node = MAPPER.readTree(message.getPayload());
            var typeNode = node == null ? null : node.get("type");
            if (typeNode != null && "subscribe".equals(typeNode.asText())) {
                int depth = node.has("depth") ? node.get("depth").asInt(20) : 20;
                session.getAttributes().put("depth", Math.min(Math.max(depth, 1), 100));
            }
        } catch (RuntimeException e) { // Jackson 3 throws unchecked JacksonException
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
                        dispatcher.offer(session, MAPPER.writeValueAsString(filtered));
                    } catch (Exception e) {
                        log.debug("Failed to serialize/send order book update to {}: {}", session.getId(), e.getMessage());
                    }
                } else {
                    dispatcher.offer(session, json);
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
            dispatcher.offer(session, json);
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
