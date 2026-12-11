package io.lolance.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

@Component
public class ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint {

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException, ServletException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        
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
            """.formatted(UUID.randomUUID(), Instant.now().toString());
        
        response.getWriter().write(body);
    }
}