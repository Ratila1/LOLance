package io.lolance.notification.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class MdcFilterTest {

    @Test
    void addsTraceIdAndSpanIdFromHeader() throws ServletException, IOException {
        var filter = new MdcFilter();
        var request = new MockHttpServletRequest();
        request.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(org.slf4j.MDC.get("trace_id")).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(org.slf4j.MDC.get("span_id")).isEqualTo("00f067aa0ba902b7");
        
        org.slf4j.MDC.clear();
    }

    @Test
    void generatesTraceIdWhenHeaderMissing() throws ServletException, IOException {
        var filter = new MdcFilter();
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(org.slf4j.MDC.get("trace_id")).isNotNull();
        assertThat(org.slf4j.MDC.get("trace_id")).hasSize(32); // UUID without dashes
        assertThat(org.slf4j.MDC.get("span_id")).isNotNull();
        assertThat(org.slf4j.MDC.get("span_id")).hasSize(16);
        
        org.slf4j.MDC.clear();
    }

    @Test
    void clearsMdcAfterRequest() throws ServletException, IOException {
        var filter = new MdcFilter();
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response) {
                // Simulate chain doing work
            }
        };

        filter.doFilter(request, response, chain);

        assertThat(org.slf4j.MDC.get("trace_id")).isNull();
        assertThat(org.slf4j.MDC.get("span_id")).isNull();
    }
}