package io.lolance.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

@Component
public class ProblemAccessDeniedHandler implements AccessDeniedHandler {

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException, ServletException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        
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
            """.formatted(UUID.randomUUID(), Instant.now().toString());
        
        response.getWriter().write(body);
    }
}