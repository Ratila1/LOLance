package io.lolance.exchange.infrastructure.websocket;

import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.JwtService;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;
import java.util.UUID;

/**
 * WebSocket handshake auth.
 *
 * <p>Contract: the credential source is the {@code Authorization: Bearer} header
 * only. Query-string tokens are deliberately not accepted (they leak into logs /
 * history; a browser client that cannot set headers will need a short-lived
 * ticket endpoint — see follow-up). Anonymous connections (no header) are allowed
 * for the public orderbook/trades endpoints, but a <em>present but invalid</em>
 * token (malformed/expired/bad signature, unknown or non-ACTIVE player) always
 * rejects the handshake — never silently downgrades to anonymous.
 */
@Component
public class WebSocketAuthInterceptor implements HandshakeInterceptor {

    private static final Logger log = LoggerFactory.getLogger(WebSocketAuthInterceptor.class);

    private final JwtService jwtService;
    private final PlayerRepository playerRepository;

    public WebSocketAuthInterceptor(JwtService jwtService, PlayerRepository playerRepository) {
        this.jwtService = jwtService;
        this.playerRepository = playerRepository;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String authHeader = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader == null) {
            return true; // anonymous: public endpoints only; privileged handlers re-check the principal
        }
        if (!authHeader.startsWith("Bearer ") || authHeader.substring(7).isBlank()) {
            log.warn("WebSocket handshake rejected: malformed Authorization header");
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        String token = authHeader.substring(7);
        UUID playerId;
        String email;
        try {
            var claims = jwtService.parse(token);
            playerId = UUID.fromString(claims.getSubject());
            email = claims.get("email", String.class);
        } catch (Exception e) {
            log.warn("WebSocket handshake rejected: invalid token ({})", e.getMessage());
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        // Mirror JwtAuthenticationFilter: a valid signature is not enough —
        // the player must exist and be ACTIVE (blocked players get no session).
        var player = playerRepository.findById(playerId)
                .filter(p -> p.status() == PlayerStatus.ACTIVE);
        if (player.isEmpty()) {
            log.warn("WebSocket handshake rejected: player {} unknown or not ACTIVE", playerId);
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        var p = player.get();
        attributes.put("principal", new PlayerPrincipal(p.id(), email, p.kind().name(), p.displayName()));
        log.debug("WebSocket authenticated for player {}", playerId);
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // No-op
    }
}
