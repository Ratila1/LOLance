package io.lolance.security;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

public class ProblemAccessDeniedHandler implements AccessDeniedHandler {

    private final MeterRegistry meterRegistry;
    private final String serviceName;

    public ProblemAccessDeniedHandler() {
        this(null, "unknown");
    }

    public ProblemAccessDeniedHandler(MeterRegistry meterRegistry, String serviceName) {
        this.meterRegistry = meterRegistry;
        this.serviceName = serviceName != null ? serviceName : "unknown";
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException, ServletException {
        if (meterRegistry != null) {
            meterRegistry.counter("security_auth_failures_total",
                    "service", serviceName,
                    "reason", "forbidden").increment();
        }
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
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
              "title": "Forbidden",
              "status": 403,
              "code": "FORBIDDEN",
              "detail": "Access denied",
              "traceId": "%s",
              "timestamp": "%s"
            }
            """.formatted(traceId, Instant.now().toString());

        response.getWriter().write(body);
    }
}