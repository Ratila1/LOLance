package io.lolance.security;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

public class ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final MeterRegistry meterRegistry;
    private final String serviceName;

    public ProblemAuthenticationEntryPoint() {
        this(null, "unknown");
    }

    public ProblemAuthenticationEntryPoint(MeterRegistry meterRegistry, String serviceName) {
        this.meterRegistry = meterRegistry;
        this.serviceName = serviceName != null ? serviceName : "unknown";
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException, ServletException {
        if (meterRegistry != null) {
            meterRegistry.counter("security_auth_failures_total",
                    "service", serviceName,
                    "reason", "unauthorized").increment();
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);

        String traceId = MDC.get("traceId");
        if (traceId == null || traceId.isBlank()) {
            traceId = MDC.get("trace_id");
        }
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString();
        }

        var body = """
            {
              "type": "about:blank",
              "title": "Unauthorized",
              "status": 401,
              "code": "UNAUTHORIZED",
              "detail": "Authentication required",
              "traceId": "%s",
              "timestamp": "%s"
            }
            """.formatted(traceId, Instant.now().toString());

        response.getWriter().write(body);
    }
}