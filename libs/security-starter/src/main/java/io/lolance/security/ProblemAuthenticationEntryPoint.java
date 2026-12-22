package io.lolance.security;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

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
        ProblemJsonWriter.write(
                response,
                HttpServletResponse.SC_UNAUTHORIZED,
                "Unauthorized",
                "UNAUTHORIZED",
                "Authentication required"
        );
    }
}