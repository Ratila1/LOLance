package io.lolance.security;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public class StaticTokenFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(StaticTokenFilter.class);
    private static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    private static final String ADMIN_TOKEN_HEADER = "X-Admin-Token";

    private final byte[] internalTokenHash;
    private final byte[] adminTokenHash;
    private final MeterRegistry meterRegistry;
    private final String serviceName;

    public StaticTokenFilter(String internalToken, String adminToken) {
        this(internalToken, adminToken, null, "unknown");
    }

    public StaticTokenFilter(String internalToken,
                             String adminToken,
                             MeterRegistry meterRegistry,
                             String serviceName) {
        this.internalTokenHash = isConfigured(internalToken) ? hash(internalToken) : null;
        this.adminTokenHash = isConfigured(adminToken) ? hash(adminToken) : null;
        this.meterRegistry = meterRegistry;
        this.serviceName = serviceName != null ? serviceName : "unknown";
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        List<GrantedAuthority> authorities = new ArrayList<>(2);
        String principal = null;

        String internalTokenHeader = request.getHeader(INTERNAL_TOKEN_HEADER);
        if (internalTokenHeader != null && !internalTokenHeader.isBlank()) {
            if (internalTokenHash != null && MessageDigest.isEqual(hash(internalTokenHeader), internalTokenHash)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_INTERNAL"));
                principal = "INTERNAL";
            } else {
                recordFailure("invalid_internal_token");
                log.warn("Rejected invalid {} header on {} {}", INTERNAL_TOKEN_HEADER, request.getMethod(), request.getRequestURI());
            }
        }

        String adminTokenHeader = request.getHeader(ADMIN_TOKEN_HEADER);
        if (adminTokenHeader != null && !adminTokenHeader.isBlank()) {
            if (adminTokenHash != null && MessageDigest.isEqual(hash(adminTokenHeader), adminTokenHash)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
                principal = principal == null ? "ADMIN" : "INTERNAL_ADMIN";
            } else {
                recordFailure("invalid_admin_token");
                log.warn("Rejected invalid {} header on {} {}", ADMIN_TOKEN_HEADER, request.getMethod(), request.getRequestURI());
            }
        }

        if (!authorities.isEmpty()) {
            var authentication = new UsernamePasswordAuthenticationToken(principal, null, authorities);
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }

        filterChain.doFilter(request, response);
    }

    private void recordFailure(String reason) {
        if (meterRegistry != null) {
            meterRegistry.counter("security_auth_failures_total",
                    "service", serviceName,
                    "reason", reason).increment();
        }
    }

    private static boolean isConfigured(String token) {
        return token != null && !token.isBlank();
    }

    private static byte[] hash(String input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
