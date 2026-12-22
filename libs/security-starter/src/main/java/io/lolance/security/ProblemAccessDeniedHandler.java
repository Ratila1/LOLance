package io.lolance.security;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;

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
        ProblemJsonWriter.write(
                response,
                HttpServletResponse.SC_FORBIDDEN,
                "Forbidden",
                "FORBIDDEN",
                "Access denied"
        );
    }
}