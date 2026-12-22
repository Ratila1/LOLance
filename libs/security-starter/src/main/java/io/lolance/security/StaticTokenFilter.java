package io.lolance.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

public class StaticTokenFilter extends OncePerRequestFilter {

    private static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    private static final String ADMIN_TOKEN_HEADER = "X-Admin-Token";

    private final byte[] internalTokenHash;
    private final byte[] adminTokenHash;

    public StaticTokenFilter(String internalToken, String adminToken) {
        this.internalTokenHash = isConfigured(internalToken) ? hash(internalToken) : null;
        this.adminTokenHash = isConfigured(adminToken) ? hash(adminToken) : null;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String internalTokenHeader = request.getHeader(INTERNAL_TOKEN_HEADER);
        if (internalTokenHash != null
                && internalTokenHeader != null
                && !internalTokenHeader.isBlank()
                && MessageDigest.isEqual(hash(internalTokenHeader), internalTokenHash)) {
            setAuthentication("INTERNAL");
            filterChain.doFilter(request, response);
            return;
        }

        String adminTokenHeader = request.getHeader(ADMIN_TOKEN_HEADER);
        if (adminTokenHash != null
                && adminTokenHeader != null
                && !adminTokenHeader.isBlank()
                && MessageDigest.isEqual(hash(adminTokenHeader), adminTokenHash)) {
            setAuthentication("ADMIN");
            filterChain.doFilter(request, response);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static boolean isConfigured(String token) {
        return token != null && !token.isBlank();
    }

    private void setAuthentication(String role) {
        var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
        var authentication = new UsernamePasswordAuthenticationToken(role, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static byte[] hash(String input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}