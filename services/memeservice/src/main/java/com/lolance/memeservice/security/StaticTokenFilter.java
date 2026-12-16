package com.lolance.memeservice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

public class StaticTokenFilter extends OncePerRequestFilter {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    public static final String ADMIN_TOKEN_HEADER = "X-Admin-Token";

    private final byte[] internalTokenHash;
    private final byte[] adminTokenHash;

    public StaticTokenFilter(String internalToken, String adminToken) {
        this.internalTokenHash = isConfigured(internalToken) ? sha256(internalToken) : null;
        this.adminTokenHash = isConfigured(adminToken) ? sha256(adminToken) : null;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        if (matches(request.getHeader(INTERNAL_TOKEN_HEADER), internalTokenHash)) {
            setAuthentication("INTERNAL");
            filterChain.doFilter(request, response);
            return;
        }

        if (matches(request.getHeader(ADMIN_TOKEN_HEADER), adminTokenHash)) {
            setAuthentication("ADMIN");
            filterChain.doFilter(request, response);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static boolean isConfigured(String token) {
        return token != null && !token.isBlank();
    }

    private static boolean matches(String headerValue, byte[] expectedHash) {
        if (expectedHash == null || headerValue == null || headerValue.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(sha256(headerValue), expectedHash);
    }

    private static void setAuthentication(String role) {
        var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
        var authentication = new UsernamePasswordAuthenticationToken(role, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }
}
