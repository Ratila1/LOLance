package io.lolance.notification.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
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
        var capturedTraceId = new String[1];
        var capturedSpanId = new String[1];
        var chain = new MockFilterChain() {
            @Override
            public void doFilter(ServletRequest request, ServletResponse response) {
                capturedTraceId[0] = org.slf4j.MDC.get("trace_id");
                capturedSpanId[0] = org.slf4j.MDC.get("span_id");
            }
        };

        filter.doFilter(request, response, chain);

        assertThat(capturedTraceId[0]).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(capturedSpanId[0]).isEqualTo("00f067aa0ba902b7");
        assertThat(org.slf4j.MDC.get("trace_id")).isNull();
        assertThat(org.slf4j.MDC.get("span_id")).isNull();
    }

    @Test
    void generatesTraceIdWhenHeaderMissing() throws ServletException, IOException {
        var filter = new MdcFilter();
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var capturedTraceId = new String[1];
        var capturedSpanId = new String[1];
        var chain = new MockFilterChain() {
            @Override
            public void doFilter(ServletRequest request, ServletResponse response) {
                capturedTraceId[0] = org.slf4j.MDC.get("trace_id");
                capturedSpanId[0] = org.slf4j.MDC.get("span_id");
            }
        };

        filter.doFilter(request, response, chain);

        assertThat(capturedTraceId[0]).isNotNull();
        assertThat(capturedTraceId[0]).hasSize(32); // UUID without dashes
        assertThat(capturedSpanId[0]).isNotNull();
        assertThat(capturedSpanId[0]).hasSize(16);
        assertThat(org.slf4j.MDC.get("trace_id")).isNull();
        assertThat(org.slf4j.MDC.get("span_id")).isNull();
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

    @Test
    void rejectsInvalidOrInjectionTraceparentHeader() throws ServletException, IOException {
        var filter = new MdcFilter();
        var request = new MockHttpServletRequest();
        request.addHeader("traceparent", "00-evil\",\"injected\":\"1-00f067aa0ba902b7-01");
        var response = new MockHttpServletResponse();
        var capturedTraceId = new String[1];
        var chain = new MockFilterChain() {
            @Override
            public void doFilter(ServletRequest request, ServletResponse response) {
                capturedTraceId[0] = org.slf4j.MDC.get("trace_id");
            }
        };

        filter.doFilter(request, response, chain);

        assertThat(capturedTraceId[0]).matches("^[0-9a-f]{32}$");
        assertThat(capturedTraceId[0]).doesNotContain("evil");
    }
}