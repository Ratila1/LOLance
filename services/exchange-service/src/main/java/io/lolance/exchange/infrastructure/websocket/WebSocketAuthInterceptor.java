package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.infrastructure.security.JwtService;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;
import java.util.UUID;
import java.util.Optional;

@Component
public class WebSocketAuthInterceptor implements HandshakeInterceptor {

    private static final Logger log = LoggerFactory.getLogger(WebSocketAuthInterceptor.class);

    private final JwtService jwtService;

    public WebSocketAuthInterceptor(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        // Try to get token from query parameter (for browser EventSource/WebSocket)
        String token = extractTokenFromQuery(request.getURI().getQuery());
        
        // Also check Authorization header
        if (token == null) {
            token = extractTokenFromHeader(request.getHeaders().getFirst("Authorization"));
        }

        if (token != null) {
            try {
                var claims = jwtService.parse(token);
                UUID playerId = UUID.fromString(claims.getSubject());
                String email = claims.get("email", String.class);
                String kind = claims.get("kind", String.class);
                
                PlayerPrincipal principal = new PlayerPrincipal(playerId, email, kind, null);
                attributes.put("principal", principal);
                log.debug("WebSocket authenticated for player {}", playerId);
            } catch (Exception e) {
                log.warn("WebSocket authentication failed: {}", e.getMessage());
                // Allow connection but without principal - handler will reject privileged operations
            }
        }

        return true; // Allow handshake to proceed (public endpoints like orderbook don't require auth)
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // No-op
    }

    private String extractTokenFromQuery(String query) {
        if (query == null) return null;
        for (String param : query.split("&")) {
            String[] kv = param.split("=", 2);
            if (kv.length == 2 && "token".equals(kv[0])) {
                return kv[1];
            }
        }
        return null;
    }

    private String extractTokenFromHeader(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return null;
        }
        return authHeader.substring(7);
    }
}