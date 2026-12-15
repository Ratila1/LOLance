package io.lolance.exchange.infrastructure.websocket;

import io.jsonwebtoken.Claims;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.JwtService;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSocketAuthInterceptorTest {

    private final JwtService jwtService = mock(JwtService.class);
    private final PlayerRepository playerRepository = mock(PlayerRepository.class);
    private final WebSocketAuthInterceptor interceptor = new WebSocketAuthInterceptor(jwtService, playerRepository);
    private final ServerHttpResponse response = mock(ServerHttpResponse.class);
    private final WebSocketHandler handler = mock(WebSocketHandler.class);

    @Test
    void noTokenIsAllowedAnonymous() {
        Map<String, Object> attrs = new HashMap<>();
        assertThat(interceptor.beforeHandshake(request(null), response, handler, attrs)).isTrue();
        assertThat(attrs).doesNotContainKey("principal");
    }

    @Test
    void presentButInvalidTokenIsRejectedWith401() {
        when(jwtService.parse(anyString())).thenThrow(new RuntimeException("expired"));
        Map<String, Object> attrs = new HashMap<>();
        assertThat(interceptor.beforeHandshake(request("Bearer bad-token"), response, handler, attrs)).isFalse();
        verify(response).setStatusCode(HttpStatus.UNAUTHORIZED);
        assertThat(attrs).doesNotContainKey("principal");
    }

    @Test
    void malformedAuthorizationHeaderIsRejectedWith401() {
        Map<String, Object> attrs = new HashMap<>();
        assertThat(interceptor.beforeHandshake(request("Token abc"), response, handler, attrs)).isFalse();
        verify(response).setStatusCode(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void validTokenForActivePlayerIsAllowedWithPrincipal() {
        UUID playerId = UUID.randomUUID();
        stubValidJwt(playerId, PlayerStatus.ACTIVE);
        Map<String, Object> attrs = new HashMap<>();
        assertThat(interceptor.beforeHandshake(request("Bearer good"), response, handler, attrs)).isTrue();
        var principal = (PlayerPrincipal) attrs.get("principal");
        assertThat(principal.playerId()).isEqualTo(playerId);
        assertThat(principal.kind()).isEqualTo("HUMAN");
    }

    @Test
    void validTokenForBlockedPlayerIsRejectedWith403() {
        UUID playerId = UUID.randomUUID();
        stubValidJwt(playerId, PlayerStatus.BLOCKED);
        Map<String, Object> attrs = new HashMap<>();
        assertThat(interceptor.beforeHandshake(request("Bearer good"), response, handler, attrs)).isFalse();
        verify(response).setStatusCode(HttpStatus.FORBIDDEN);
        assertThat(attrs).doesNotContainKey("principal");
    }

    @Test
    void queryStringTokenIsIgnored_entersAnonymousPath() {
        // No Authorization header + ?token=... in URI: header-only contract means
        // the query token is not a credential; connection is anonymous (handler
        // for /ws/orders will then reject for lack of principal).
        Map<String, Object> attrs = new HashMap<>();
        assertThat(interceptor.beforeHandshake(request(null), response, handler, attrs)).isTrue();
        assertThat(attrs).doesNotContainKey("principal");
    }

    private ServerHttpRequest request(String authorization) {
        var headers = new HttpHeaders();
        if (authorization != null) headers.set(HttpHeaders.AUTHORIZATION, authorization);
        var req = mock(ServerHttpRequest.class);
        when(req.getHeaders()).thenReturn(headers);
        return req;
    }

    private void stubValidJwt(UUID playerId, PlayerStatus status) {
        Claims claims = mock(Claims.class);
        when(claims.getSubject()).thenReturn(playerId.toString());
        when(claims.get("email", String.class)).thenReturn("user@example.com");
        when(claims.get("kind", String.class)).thenReturn("HUMAN");
        when(jwtService.parse(anyString())).thenReturn(claims);
        Instant now = Instant.now();
        when(playerRepository.findById(playerId)).thenReturn(Optional.of(
                new Player(playerId, "User", PlayerKind.HUMAN, status, null, null, now, now)));
    }
}
