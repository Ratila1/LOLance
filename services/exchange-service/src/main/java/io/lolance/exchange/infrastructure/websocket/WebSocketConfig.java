package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.infrastructure.security.JwtService;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final TradeBroadcastPublisher publisher;
    private final OrderBookWebSocketHandler orderBookWebSocketHandler;
    private final TradesWebSocketHandler tradesWebSocketHandler;
    private final UserOrdersWebSocketHandler userOrdersWebSocketHandler;
    private final JwtService jwtService;

    public WebSocketConfig(TradeBroadcastPublisher publisher,
                           OrderBookWebSocketHandler orderBookWebSocketHandler,
                           TradesWebSocketHandler tradesWebSocketHandler,
                           UserOrdersWebSocketHandler userOrdersWebSocketHandler,
                           JwtService jwtService) {
        this.publisher = publisher;
        this.orderBookWebSocketHandler = orderBookWebSocketHandler;
        this.tradesWebSocketHandler = tradesWebSocketHandler;
        this.userOrdersWebSocketHandler = userOrdersWebSocketHandler;
        this.jwtService = jwtService;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(orderBookWebSocketHandler, "/ws/orderbook/{ticker}")
                .addInterceptors(authInterceptor())
                .setAllowedOrigins("*");

        registry.addHandler(tradesWebSocketHandler, "/ws/trades/{ticker}")
                .addInterceptors(authInterceptor())
                .setAllowedOrigins("*");

        registry.addHandler(userOrdersWebSocketHandler, "/ws/orders")
                .addInterceptors(authInterceptor())
                .setAllowedOrigins("*");
    }

    public WebSocketAuthInterceptor authInterceptor() {
        return new WebSocketAuthInterceptor(jwtService);
    }
}