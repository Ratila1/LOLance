package io.lolance.security;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthenticationFilter.class);
    private static final String API_KEY_HEADER = "X-API-Key";
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> ALLOWED_PLAYER_KINDS = Set.of("HUMAN", "BOT", "MARKET_MAKER", "USER");

    private final ApiKeyVerifier verifier;
    private final MeterRegistry meterRegistry;
    private final String serviceName;

    public ApiKeyAuthenticationFilter(ApiKeyVerifier verifier) {
        this(verifier, null, "unknown");
    }

    public ApiKeyAuthenticationFilter(ApiKeyVerifier verifier, MeterRegistry meterRegistry, String serviceName) {
        this.verifier = verifier;
        this.meterRegistry = meterRegistry;
        this.serviceName = serviceName != null ? serviceName : "unknown";
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() != null) {
            filterChain.doFilter(request, response);
            return;
        }

        Optional<PlayerPrincipal> principalOpt;
        try {
            principalOpt = resolvePrincipal(request);
        } catch (AuthBackendUnavailableException ex) {
            log.warn("API key introspection backend unavailable: {}", ex.getMessage());
            recordFailure("introspect_unavailable");
            writeServiceUnavailable(response);
            return;
        }
        if (principalOpt.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }

        PlayerPrincipal principal = principalOpt.get();
        String normalizedKind = normalizeAllowedKind(principal.kind());
        if (normalizedKind == null) {
            log.warn("Rejected principal with disallowed kind for playerId={}", principal.playerId());
            recordFailure("invalid_principal_kind");
            filterChain.doFilter(request, response);
            return;
        }

        var authorities = List.of(
                new SimpleGrantedAuthority("ROLE_PLAYER"),
                new SimpleGrantedAuthority("ROLE_" + normalizedKind)
        );

        var authentication = new UsernamePasswordAuthenticationToken(
                principal, null, authorities);

        SecurityContextHolder.getContext().setAuthentication(authentication);

        MDC.put("playerId", principal.playerId().toString());
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove("playerId");
        }
    }

    private Optional<PlayerPrincipal> resolvePrincipal(HttpServletRequest request) {
        String apiKey = request.getHeader(API_KEY_HEADER);
        if (apiKey != null && !apiKey.isBlank()) {
            Optional<PlayerPrincipal> principalOpt = verifier.verify(apiKey);
            if (principalOpt.isEmpty()) {
                recordFailure("invalid_api_key");
                log.debug("Invalid or revoked API key: prefix={}", safeKeyPrefix(apiKey));
            }
            return principalOpt;
        }

        String authHeader = request.getHeader(AUTHORIZATION_HEADER);
        if (authHeader != null && authHeader.length() > BEARER_PREFIX.length()
                && authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String token = authHeader.substring(BEARER_PREFIX.length()).trim();
            if (!token.isEmpty()) {
                Optional<PlayerPrincipal> principalOpt = verifier.verifyBearerToken(token);
                if (principalOpt.isEmpty()) {
                    recordFailure("invalid_bearer_token");
                    log.debug("Invalid or expired bearer token");
                }
                return principalOpt;
            }
        }

        return Optional.empty();
    }

    private static String normalizeAllowedKind(String rawKind) {
        if (rawKind == null || rawKind.isBlank()) {
            return null;
        }
        String normalized = rawKind.trim().toUpperCase(Locale.ROOT);
        return ALLOWED_PLAYER_KINDS.contains(normalized) ? normalized : null;
    }

    private static String safeKeyPrefix(String apiKey) {
        String trimmed = apiKey.trim();
        if (trimmed.length() < 16) {
            return "<redacted>";
        }
        return trimmed.substring(0, 8).replaceAll("[\\r\\n\\p{Cntrl}]", "_");
    }

    private void recordFailure(String reason) {
        if (meterRegistry != null) {
            meterRegistry.counter("security_auth_failures_total",
                    "service", serviceName,
                    "reason", reason).increment();
        }
    }

    private static void writeServiceUnavailable(HttpServletResponse response) throws IOException {
        ProblemJsonWriter.write(
                response,
                HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                "Service Unavailable",
                "SERVICE_UNAVAILABLE",
                "Authentication service temporarily unavailable"
        );
    }
}
