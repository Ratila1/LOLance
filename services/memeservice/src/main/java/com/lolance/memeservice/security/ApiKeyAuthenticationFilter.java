package com.lolance.memeservice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Slf4j
@RequiredArgsConstructor
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    public static final String API_KEY_HEADER = "X-API-Key";
    private static final String MDC_PLAYER_ID = "playerId";

    private final ApiKeyVerifier verifier;

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() != null) {
            filterChain.doFilter(request, response);
            return;
        }

        String apiKey = request.getHeader(API_KEY_HEADER);
        if (apiKey == null || apiKey.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }

        Optional<PlayerPrincipal> principalOpt = verifier.verify(apiKey);
        if (principalOpt.isEmpty()) {
            log.debug("Invalid or revoked API key: prefix={}", apiKey.substring(0, Math.min(8, apiKey.length())));
            filterChain.doFilter(request, response);
            return;
        }

        PlayerPrincipal principal = principalOpt.get();
        List<SimpleGrantedAuthority> authorities = buildAuthorities(principal);
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(authentication);

        if (principal.playerId() != null) {
            MDC.put(MDC_PLAYER_ID, principal.playerId().toString());
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_PLAYER_ID);
        }
    }

    private static List<SimpleGrantedAuthority> buildAuthorities(PlayerPrincipal principal) {
        List<SimpleGrantedAuthority> authorities = new ArrayList<>(2);
        authorities.add(new SimpleGrantedAuthority("ROLE_PLAYER"));
        if (principal.kind() != null && !principal.kind().isBlank()) {
            String normalizedKind = principal.kind().trim().toUpperCase(Locale.ROOT);
            if (!"PLAYER".equals(normalizedKind)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_" + normalizedKind));
            }
        }
        return authorities;
    }
}
