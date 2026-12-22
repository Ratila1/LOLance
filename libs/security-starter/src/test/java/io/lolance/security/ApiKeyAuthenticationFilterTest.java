package io.lolance.security;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ApiKeyAuthenticationFilterTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void validApiKeySetsPrincipalAndRoles() throws ServletException, IOException {
        UUID playerId = UUID.randomUUID();
        ApiKeyVerifier verifier = new ApiKeyVerifier() {
            @Override
            public Optional<PlayerPrincipal> verify(String apiKey) {
                return "valid-key".equals(apiKey)
                        ? Optional.of(new PlayerPrincipal(playerId, "Capy", "USER"))
                        : Optional.empty();
            }
        };
        var filter = new ApiKeyAuthenticationFilter(verifier);
        var request = new MockHttpServletRequest();
        request.addHeader("X-API-Key", "valid-key");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(new PlayerPrincipal(playerId, "Capy", "USER"));
        assertThat(auth.getAuthorities()).extracting("authority")
                .containsExactlyInAnyOrder("ROLE_PLAYER", "ROLE_USER");
    }

    @Test
    void validBearerTokenSetsPrincipalAndRoles() throws ServletException, IOException {
        UUID playerId = UUID.randomUUID();
        ApiKeyVerifier verifier = new ApiKeyVerifier() {
            @Override
            public Optional<PlayerPrincipal> verify(String apiKey) {
                return Optional.empty();
            }

            @Override
            public Optional<PlayerPrincipal> verifyBearerToken(String bearerToken) {
                return "jwt-token-123".equals(bearerToken)
                        ? Optional.of(new PlayerPrincipal(playerId, "BearerUser", "USER"))
                        : Optional.empty();
            }
        };
        var filter = new ApiKeyAuthenticationFilter(verifier);
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer jwt-token-123");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(new PlayerPrincipal(playerId, "BearerUser", "USER"));
        assertThat(auth.getAuthorities()).extracting("authority")
                .containsExactlyInAnyOrder("ROLE_PLAYER", "ROLE_USER");
    }

    @Test
    void invalidBearerTokenLeavesUnauthenticated() throws ServletException, IOException {
        ApiKeyVerifier verifier = apiKey -> Optional.empty();
        var filter = new ApiKeyAuthenticationFilter(verifier);
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer bad-token");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void nonBearerAuthorizationHeaderIsIgnored() throws ServletException, IOException {
        ApiKeyVerifier verifier = new ApiKeyVerifier() {
            @Override
            public Optional<PlayerPrincipal> verify(String apiKey) {
                return Optional.empty();
            }

            @Override
            public Optional<PlayerPrincipal> verifyBearerToken(String bearerToken) {
                throw new AssertionError("Should not verify non-Bearer header");
            }
        };
        var filter = new ApiKeyAuthenticationFilter(verifier);
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Basic dXNlcjpwYXNz");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void apiKeyTakesPrecedenceOverBearerHeader() throws ServletException, IOException {
        UUID apiKeyPlayer = UUID.randomUUID();
        ApiKeyVerifier verifier = new ApiKeyVerifier() {
            @Override
            public Optional<PlayerPrincipal> verify(String apiKey) {
                return Optional.of(new PlayerPrincipal(apiKeyPlayer, "ApiKeyUser", "MARKET_MAKER"));
            }

            @Override
            public Optional<PlayerPrincipal> verifyBearerToken(String bearerToken) {
                throw new AssertionError("Bearer should not be called when X-API-Key is present");
            }
        };
        var filter = new ApiKeyAuthenticationFilter(verifier);
        var request = new MockHttpServletRequest();
        request.addHeader("X-API-Key", "mm-key");
        request.addHeader("Authorization", "Bearer some-jwt");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(new PlayerPrincipal(apiKeyPlayer, "ApiKeyUser", "MARKET_MAKER"));
        assertThat(auth.getAuthorities()).extracting("authority")
                .containsExactlyInAnyOrder("ROLE_PLAYER", "ROLE_MARKET_MAKER");
    }

    @Test
    void existingAuthenticationIsPreserved() throws ServletException, IOException {
        var existing = new UsernamePasswordAuthenticationToken(
                "ADMIN", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(existing);

        ApiKeyVerifier verifier = apiKey -> {
            throw new AssertionError("Verifier should not be called when already authenticated");
        };
        var filter = new ApiKeyAuthenticationFilter(verifier);
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer some-jwt");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(existing);
    }

    @Test
    void backendUnavailableReturns503ProblemJsonWithoutInvokingChain() throws ServletException, IOException {
        ApiKeyVerifier verifier = apiKey -> {
            throw new AuthBackendUnavailableException("exchange down", new RuntimeException("connect refused"));
        };
        var filter = new ApiKeyAuthenticationFilter(verifier);
        var request = new MockHttpServletRequest();
        request.addHeader("X-API-Key", "any-key");
        var response = new MockHttpServletResponse();
        var chainInvoked = new boolean[]{false};

        filter.doFilter(request, response, (req, res) -> chainInvoked[0] = true);

        assertThat(chainInvoked[0]).isFalse();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentType()).contains("application/problem+json");
        assertThat(response.getContentAsString()).contains("\"code\": \"SERVICE_UNAVAILABLE\"");
    }

    @Test
    void privilegedOrUnknownPrincipalKindIsRejected() throws ServletException, IOException {
        var registry = new SimpleMeterRegistry();
        for (String disallowedKind : List.of("SYSTEM", "ADMIN", "INTERNAL", "")) {
            UUID playerId = UUID.randomUUID();
            ApiKeyVerifier verifier = apiKey -> Optional.of(new PlayerPrincipal(playerId, "Bad", disallowedKind));
            var filter = new ApiKeyAuthenticationFilter(verifier, registry, "notification-service");
            var request = new MockHttpServletRequest();
            request.addHeader("X-API-Key", "valid-key");

            filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        }
        assertThat(registry.counter("security_auth_failures_total",
                "service", "notification-service", "reason", "invalid_principal_kind").count())
                .isEqualTo(4.0);
    }

    @Test
    void maliciousMdcTraceIdIsEscapedIn503ProblemJson() throws ServletException, IOException {
        MDC.put("trace_id", "evil\",\"injected\":\"true");
        try {
            ApiKeyVerifier verifier = apiKey -> {
                throw new AuthBackendUnavailableException("down", new RuntimeException("timeout"));
            };
            var filter = new ApiKeyAuthenticationFilter(verifier);
            var request = new MockHttpServletRequest();
            request.addHeader("X-API-Key", "any-key");
            var response = new MockHttpServletResponse();

            filter.doFilter(request, response, new MockFilterChain());

            String body = response.getContentAsString();
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(body).contains("\\\"injected\\\"");
            assertThat(body).doesNotContain("\"injected\":\"true\"");
        } finally {
            MDC.remove("trace_id");
        }
    }
}
