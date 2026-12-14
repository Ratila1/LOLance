package io.lolance.exchange.infrastructure.security;

import io.jsonwebtoken.Claims;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/**
 * Credential priority policy (based on filter order in SecurityConfig):
 * InternalTokenFilter -&gt; AdminTokenFilter -&gt; ApiKeyAuthenticationFilter -&gt; JwtAuthenticationFilter.
 * The first successfully established authentication wins: once the SecurityContext already
 * has an authentication, later filters must neither overwrite it nor clear it on parse errors.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private final JwtService jwtService;
    private final PlayerRepository playerRepository;

    public JwtAuthenticationFilter(JwtService jwtService, PlayerRepository playerRepository) {
        this.jwtService = jwtService;
        this.playerRepository = playerRepository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith("Bearer ")) {
                String token = header.substring(7);
                try {
                    Claims claims = jwtService.parse(token);
                    UUID playerId = UUID.fromString(claims.getSubject());
                    String email = claims.get("email", String.class);
                    playerRepository.findById(playerId)
                            .filter(player -> player.status() == PlayerStatus.ACTIVE)
                            .ifPresent(player -> {
                                PlayerPrincipal principal = new PlayerPrincipal(
                                        player.id(), email, player.kind().name(), player.displayName());
                                var auth = new UsernamePasswordAuthenticationToken(
                                        principal,
                                        null,
                                        List.of(new SimpleGrantedAuthority("ROLE_" + player.kind().name()))
                                );
                                SecurityContextHolder.getContext().setAuthentication(auth);
                            });
                } catch (Exception ignored) {
                    // Proceed unauthenticated; never clear an authentication established by an earlier filter.
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
