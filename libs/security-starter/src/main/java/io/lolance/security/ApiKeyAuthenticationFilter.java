package io.lolance.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthenticationFilter.class);
    private static final String API_KEY_HEADER = "X-API-Key";
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private final ApiKeyVerifier verifier;

    public ApiKeyAuthenticationFilter(ApiKeyVerifier verifier) {
        this.verifier = verifier;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() != null) {
            filterChain.doFilter(request, response);
            return;
        }

        Optional<PlayerPrincipal> principalOpt = resolvePrincipal(request);
        if (principalOpt.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }

        PlayerPrincipal principal = principalOpt.get();

        var authorities = List.of(
                new SimpleGrantedAuthority("ROLE_PLAYER"),
                new SimpleGrantedAuthority("ROLE_" + principal.kind())
        );

        var authentication = new UsernamePasswordAuthenticationToken(
                principal, null, authorities);

        SecurityContextHolder.getContext().setAuthentication(authentication);

        org.slf4j.MDC.put("playerId", principal.playerId().toString());
        try {
            filterChain.doFilter(request, response);
        } finally {
            org.slf4j.MDC.remove("playerId");
        }
    }

    private Optional<PlayerPrincipal> resolvePrincipal(HttpServletRequest request) {
        String apiKey = request.getHeader(API_KEY_HEADER);
        if (apiKey != null && !apiKey.isBlank()) {
            Optional<PlayerPrincipal> principalOpt = verifier.verify(apiKey);
            if (principalOpt.isEmpty()) {
                log.debug("Invalid or revoked API key: prefix={}", apiKey.substring(0, Math.min(8, apiKey.length())));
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
                    log.debug("Invalid or expired bearer token");
                }
                return principalOpt;
            }
        }

        return Optional.empty();
    }
}