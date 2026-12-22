package com.lolance.memeservice.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class StaticTokenFilterTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatesInternalRoleWhenInternalTokenMatches() throws Exception {
        StaticTokenFilter filter = new StaticTokenFilter("secret-internal", "secret-admin");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(StaticTokenFilter.INTERNAL_TOKEN_HEADER, "secret-internal");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_INTERNAL");
        verify(chain).doFilter(request, response);
    }

    @Test
    void authenticatesAdminRoleWhenAdminTokenMatches() throws Exception {
        StaticTokenFilter filter = new StaticTokenFilter("secret-internal", "secret-admin");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(StaticTokenFilter.ADMIN_TOKEN_HEADER, "secret-admin");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_ADMIN");
        verify(chain).doFilter(request, response);
    }

    @Test
    void leavesUnauthenticatedWhenTokenDoesNotMatch() throws Exception {
        StaticTokenFilter filter = new StaticTokenFilter("secret-internal", "secret-admin");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(StaticTokenFilter.ADMIN_TOKEN_HEADER, "wrong-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    void failsClosedWhenConfiguredTokensAreBlank() throws Exception {
        StaticTokenFilter filter = new StaticTokenFilter("   ", "");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(StaticTokenFilter.INTERNAL_TOKEN_HEADER, "");
        request.addHeader(StaticTokenFilter.ADMIN_TOKEN_HEADER, "   ");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }
}
