package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.api.dto.ExchangeDtos;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Централизованный издатель обновлений стакана, сделок и личных ордеров для WebSocket-сессий.
 * Хендлеры регистрируются через set-методы; публикация рассылается всем хендлерам,
 * фильтрация по тикеру/игроку выполняется внутри хендлера по данным сессии.
 * Сами отправки асинхронны и ограничены очередями в {@link SessionMessageDispatcher}.
 */
@Component
public class TradeBroadcastPublisher implements ApplicationListener<ContextRefreshedEvent> {

    private final List<OrderBookWebSocketHandler> orderBookHandlers = new ArrayList<>();
    private final List<TradesWebSocketHandler> tradeHandlers = new ArrayList<>();
    private final UserOrdersWebSocketHandler userOrdersHandler;

    /** Test/plain constructor (no user-orders routing). */
    public TradeBroadcastPublisher() {
        this(null);
    }

    @Autowired
    public TradeBroadcastPublisher(UserOrdersWebSocketHandler userOrdersHandler) {
        this.userOrdersHandler = userOrdersHandler;
    }

    public void registerOrderBook(OrderBookWebSocketHandler handler) {
        orderBookHandlers.add(handler);
    }

    public void registerTrades(TradesWebSocketHandler handler) {
        tradeHandlers.add(handler);
    }

    public void publishOrderBook(String ticker, ExchangeDtos.OrderBookResponse orderBook) {
        for (OrderBookWebSocketHandler h : orderBookHandlers) {
            h.broadcastOrderBookUpdate(ticker, orderBook);
        }
    }

    public void publishTrade(String ticker, ExchangeDtos.TradeResponse trade) {
        for (TradesWebSocketHandler h : tradeHandlers) {
            h.broadcastTrade(ticker, trade);
        }
    }

    public void publishOrderUpdate(UUID playerId, ExchangeDtos.OrderResponse order) {
        if (userOrdersHandler != null) {
            userOrdersHandler.broadcastOrderUpdate(playerId, order);
        }
    }

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        // no-op
    }
}
