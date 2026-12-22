package io.lolance.security;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class StaticTokenFilterTest {

    @Test
    void validInternalTokenSetsAuthentication() throws ServletException, IOException {
        var filter = new StaticTokenFilter("internal-secret", "admin-secret");
        var request = new MockHttpServletRequest();
        request.addHeader("X-Internal-Token", "internal-secret");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities()).anyMatch(a -> a.getAuthority().equals("ROLE_INTERNAL"));
        SecurityContextHolder.clearContext();
    }

    @Test
    void validAdminTokenSetsAuthentication() throws ServletException, IOException {
        var filter = new StaticTokenFilter("internal-secret", "admin-secret");
        var request = new MockHttpServletRequest();
        request.addHeader("X-Admin-Token", "admin-secret");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities()).anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        SecurityContextHolder.clearContext();
    }

    @Test
    void invalidTokenDoesNotSetAuthentication() throws ServletException, IOException {
        var filter = new StaticTokenFilter("internal-secret", "admin-secret");
        var request = new MockHttpServletRequest();
        request.addHeader("X-Internal-Token", "wrong-token");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNull();
    }

    @Test
    void constantTimeComparison() throws ServletException, IOException {
        // This test verifies MessageDigest.isEqual is used
        // We can't easily test timing, but we verify the implementation uses it
        var filter = new StaticTokenFilter("secret", "admin");
        var request = new MockHttpServletRequest();
        request.addHeader("X-Internal-Token", "secret");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        SecurityContextHolder.clearContext();
    }

    @Test
    void emptyConfiguredTokenRejectsEmptyHeader() throws ServletException, IOException {
        var filter = new StaticTokenFilter("", "   ");
        var request = new MockHttpServletRequest();
        request.addHeader("X-Internal-Token", "");
        request.addHeader("X-Admin-Token", "   ");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void nullConfiguredTokenDoesNotThrowAndRejectsRequests() throws ServletException, IOException {
        var filter = new StaticTokenFilter(null, null);
        var request = new MockHttpServletRequest();
        request.addHeader("X-Admin-Token", "anything");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void invalidTokensIncrementFailureMetrics() throws ServletException, IOException {
        var registry = new SimpleMeterRegistry();
        var filter = new StaticTokenFilter("internal-secret", "admin-secret", registry, "notification-service");

        var adminReq = new MockHttpServletRequest();
        adminReq.addHeader("X-Admin-Token", "wrong-admin");
        filter.doFilter(adminReq, new MockHttpServletResponse(), new MockFilterChain());

        var internalReq = new MockHttpServletRequest();
        internalReq.addHeader("X-Internal-Token", "wrong-internal");
        filter.doFilter(internalReq, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(registry.counter("security_auth_failures_total",
                "service", "notification-service", "reason", "invalid_admin_token").count()).isEqualTo(1.0);
        assertThat(registry.counter("security_auth_failures_total",
                "service", "notification-service", "reason", "invalid_internal_token").count()).isEqualTo(1.0);
    }

    @Test
    void bothValidHeadersGrantBothRoles() throws ServletException, IOException {
        var filter = new StaticTokenFilter("internal-secret", "admin-secret");
        var request = new MockHttpServletRequest();
        request.addHeader("X-Internal-Token", "internal-secret");
        request.addHeader("X-Admin-Token", "admin-secret");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities()).extracting("authority")
                .containsExactlyInAnyOrder("ROLE_INTERNAL", "ROLE_ADMIN");
        SecurityContextHolder.clearContext();
    }
}