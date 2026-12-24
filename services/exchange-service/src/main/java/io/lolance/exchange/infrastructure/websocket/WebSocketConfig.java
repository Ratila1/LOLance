package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.JwtService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

import java.util.Arrays;

@Configuration
@EnableWebSocket
public class WebSocketConfig {

    // Container limits (hardcoded constants; no application.yml change in this phase).
    // Idle timeout: drop half-open/dead sessions after 5 min of silence.
    static final long MAX_SESSION_IDLE_TIMEOUT_MS = 300_000L;
    // Max inbound text/binary frame buffer: subscribe messages are tiny; 64 KiB is generous headroom.
    static final int MAX_MESSAGE_BUFFER_SIZE = 64 * 1024;
    // Async (non-blocking) send timeout for the container's own send path; our dispatcher
    // is the primary backpressure mechanism, this only bounds a single container send.
    static final long ASYNC_SEND_TIMEOUT_MS = 10_000L;

    private final TradeBroadcastPublisher publisher;
    private final OrderBookWebSocketHandler orderBookWebSocketHandler;
    private final TradesWebSocketHandler tradesWebSocketHandler;
    private final UserOrdersWebSocketHandler userOrdersWebSocketHandler;
    private final JwtService jwtService;
    private final PlayerRepository playerRepository;

    // Same property + default as CorsConfig so WS and HTTP origins cannot drift apart.
    @Value("${exchange.cors.allowed-origins:http://localhost:5173,http://localhost:3000}")
    private String[] allowedOrigins;

    public WebSocketConfig(TradeBroadcastPublisher publisher,
                           OrderBookWebSocketHandler orderBookWebSocketHandler,
                           TradesWebSocketHandler tradesWebSocketHandler,
                           UserOrdersWebSocketHandler userOrdersWebSocketHandler,
                           JwtService jwtService,
                           PlayerRepository playerRepository) {
        this.publisher = publisher;
        this.orderBookWebSocketHandler = orderBookWebSocketHandler;
        this.tradesWebSocketHandler = tradesWebSocketHandler;
        this.userOrdersWebSocketHandler = userOrdersWebSocketHandler;
        this.jwtService = jwtService;
        this.playerRepository = playerRepository;
    }

    @Bean
    public WebSocketConfigurer webSocketConfigurer() {
        return registry -> {
            // Mirror CorsConfig: wildcard entries are origin patterns, not literals.
            String[] exactOrigins = Arrays.stream(allowedOrigins)
                    .filter(origin -> !origin.contains("*"))
                    .toArray(String[]::new);
            String[] originPatterns = Arrays.stream(allowedOrigins)
                    .filter(origin -> origin.contains("*"))
                    .toArray(String[]::new);

            registry.addHandler(orderBookWebSocketHandler, "/ws/orderbook/{ticker}")
                    .addInterceptors(authInterceptor())
                    .setAllowedOrigins(exactOrigins)
                    .setAllowedOriginPatterns(originPatterns);

            registry.addHandler(tradesWebSocketHandler, "/ws/trades/{ticker}")
                    .addInterceptors(authInterceptor())
                    .setAllowedOrigins(exactOrigins)
                    .setAllowedOriginPatterns(originPatterns);

            registry.addHandler(userOrdersWebSocketHandler, "/ws/orders")
                    .addInterceptors(authInterceptor())
                    .setAllowedOrigins(exactOrigins)
                    .setAllowedOriginPatterns(originPatterns);
            // Session-count limit: the servlet container offers no per-endpoint session
            // cap via ServletServerContainerFactoryBean; left as a follow-up rather than
            // building a bespoke gate. The bounded per-session dispatcher queue already
            // caps memory a slow session can accumulate.
        };
    }

    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxSessionIdleTimeout(MAX_SESSION_IDLE_TIMEOUT_MS);
        container.setMaxTextMessageBufferSize(MAX_MESSAGE_BUFFER_SIZE);
        container.setMaxBinaryMessageBufferSize(MAX_MESSAGE_BUFFER_SIZE);
        container.setAsyncSendTimeout(ASYNC_SEND_TIMEOUT_MS);
        return container;
    }

    public WebSocketAuthInterceptor authInterceptor() {
        return new WebSocketAuthInterceptor(jwtService, playerRepository);
    }
}
