package io.lolance.exchange.infrastructure.security;

import io.jsonwebtoken.Claims;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    private final JwtService jwtService = mock(JwtService.class);
    private final PlayerRepository playerRepository = mock(PlayerRepository.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, playerRepository);
    private final FilterChain chain = mock(FilterChain.class);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void existingAuthenticationIsNotOverwrittenByValidForeignJwt() throws Exception {
        UUID presetId = UUID.randomUUID();
        UUID foreignId = UUID.randomUUID();
        var presetAuth = new UsernamePasswordAuthenticationToken(
                new PlayerPrincipal(presetId, "api@example.com", "HUMAN", "ApiUser"),
                null, List.of());
        SecurityContextHolder.getContext().setAuthentication(presetAuth);
        stubValidJwt(foreignId, player(foreignId, PlayerStatus.ACTIVE));

        filter.doFilter(request("Bearer valid-token"), new MockHttpServletResponse(), chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(presetAuth);
        assertThat(((PlayerPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal()).playerId())
                .isEqualTo(presetId);
    }

    @Test
    void existingAuthenticationIsNotClearedByExpiredBearer() throws Exception {
        UUID presetId = UUID.randomUUID();
        var presetAuth = new UsernamePasswordAuthenticationToken(
                new PlayerPrincipal(presetId, "api@example.com", "HUMAN", "ApiUser"),
                null, List.of());
        SecurityContextHolder.getContext().setAuthentication(presetAuth);
        when(jwtService.parse(anyString())).thenThrow(new RuntimeException("expired"));

        filter.doFilter(request("Bearer expired-token"), new MockHttpServletResponse(), chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(presetAuth);
    }

    @Test
    void blockedPlayerWithValidJwtGetsNoAuthentication() throws Exception {
        UUID playerId = UUID.randomUUID();
        stubValidJwt(playerId, player(playerId, PlayerStatus.BLOCKED));

        filter.doFilter(request("Bearer valid-token"), new MockHttpServletResponse(), chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void activePlayerWithValidJwtIsAuthenticated() throws Exception {
        UUID playerId = UUID.randomUUID();
        stubValidJwt(playerId, player(playerId, PlayerStatus.ACTIVE));

        filter.doFilter(request("Bearer valid-token"), new MockHttpServletResponse(), chain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(((PlayerPrincipal) auth.getPrincipal()).playerId()).isEqualTo(playerId);
    }

    @Test
    void invalidJwtWithoutPresetAuthProceedsUnauthenticated() throws Exception {
        when(jwtService.parse(anyString())).thenThrow(new RuntimeException("bad signature"));

        filter.doFilter(request("Bearer bad"), new MockHttpServletResponse(), chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    private MockHttpServletRequest request(String authorization) {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", authorization);
        return request;
    }

    private void stubValidJwt(UUID playerId, Player player) {
        Claims claims = mock(Claims.class);
        when(claims.getSubject()).thenReturn(playerId.toString());
        when(claims.get("email", String.class)).thenReturn("user@example.com");
        when(claims.get("kind", String.class)).thenReturn("HUMAN");
        when(jwtService.parse(anyString())).thenReturn(claims);
        when(playerRepository.findById(playerId)).thenReturn(Optional.of(player));
    }

    private Player player(UUID id, PlayerStatus status) {
        Instant now = Instant.now();
        return new Player(id, "User", PlayerKind.HUMAN, status, null, null, now, now);
    }
}
