package io.lolance.exchange.infrastructure.security;

import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.ApiKey;
import io.lolance.exchange.infrastructure.metrics.AuthMetrics;
import io.lolance.exchange.infrastructure.persistence.ApiKeyRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

@Component
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-API-Key";
    /** Request attribute consumed by the security entry point to tag 401 metrics. */
    public static final String AUTH_FAILURE_REASON = "exchange.auth.failure-reason";

    private final ApiKeyRepository apiKeyRepository;
    private final PlayerRepository playerRepository;

    public ApiKeyAuthenticationFilter(ApiKeyRepository apiKeyRepository, PlayerRepository playerRepository) {
        this.apiKeyRepository = apiKeyRepository;
        this.playerRepository = playerRepository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            String rawKey = request.getHeader(HEADER);
            if (rawKey != null && !rawKey.isBlank()) {
                String hash = sha256Hex(rawKey.trim());
                apiKeyRepository.findByHash(hash).ifPresentOrElse(
                        apiKey -> authenticate(request, apiKey, hash),
                        () -> request.setAttribute(AUTH_FAILURE_REASON, AuthMetrics.BAD_KEY));
            }
        }
        filterChain.doFilter(request, response);
    }

    private void authenticate(HttpServletRequest request, ApiKey apiKey, String hash) {
        Instant now = Instant.now();
        if (apiKey.revoked()) {
            request.setAttribute(AUTH_FAILURE_REASON, AuthMetrics.REVOKED);
            return;
        }
        if (apiKey.expiresAt() != null && !apiKey.expiresAt().isAfter(now)) {
            request.setAttribute(AUTH_FAILURE_REASON, AuthMetrics.EXPIRED_TOKEN);
            return;
        }
        var player = playerRepository.findById(apiKey.playerId())
                .filter(p -> p.status() == PlayerStatus.ACTIVE);
        if (player.isEmpty()) {
            request.setAttribute(AUTH_FAILURE_REASON, AuthMetrics.REVOKED);
            return;
        }
        PlayerPrincipal principal = new PlayerPrincipal(
                player.get().id(), null, player.get().kind().name(), player.get().displayName());
        var auth = new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + player.get().kind().name()))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
        // Sampled markUsed: avoid a DB write on every request.
        if (apiKey.lastUsedAt() == null || apiKey.lastUsedAt().isBefore(now.minus(Duration.ofMinutes(5)))) {
            apiKeyRepository.markUsed(hash, now);
        }
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
