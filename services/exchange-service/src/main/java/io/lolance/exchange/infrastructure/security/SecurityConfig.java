package io.lolance.exchange.infrastructure.security;

import jakarta.servlet.http.HttpServletResponse;
import io.lolance.exchange.infrastructure.metrics.AuthMetrics;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            JwtAuthenticationFilter jwtAuthenticationFilter,
                                            ApiKeyAuthenticationFilter apiKeyAuthenticationFilter,
                                            AdminTokenFilter adminTokenFilter,
                                            InternalTokenFilter internalTokenFilter,
                                            CorsConfigurationSource corsConfigurationSource,
                                            AuthMetrics authMetrics) throws Exception {
        return http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/**").permitAll()
                        // WebSocket handshake is a normal HTTP request and must pass the security chain.
                        // Public handlers serve anonymous clients; /ws/orders and invalid presented tokens
                        // are enforced by WebSocketAuthInterceptor and UserOrdersWebSocketHandler.
                        .requestMatchers("/ws/**").permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/api/instruments",
                                "/api/instruments/*",
                                "/api/quotes",
                                "/api/orderbook/*",
                                "/api/trades"
                        ).permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        .requestMatchers("/internal/**").hasRole("INTERNAL")
                        .anyRequest().authenticated()
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            Object reason = request.getAttribute(ApiKeyAuthenticationFilter.AUTH_FAILURE_REASON);
                            authMetrics.recordFailure(reason instanceof String value ? value : AuthMetrics.NO_KEY);
                            writeProblem(response, 401, "UNAUTHORIZED", "Authentication required", request.getRequestURI());
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            writeProblem(response, 403, "FORBIDDEN", "Access denied", request.getRequestURI());
                        })
                )
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(apiKeyAuthenticationFilter, JwtAuthenticationFilter.class)
                .addFilterBefore(adminTokenFilter, ApiKeyAuthenticationFilter.class)
                .addFilterBefore(internalTokenFilter, AdminTokenFilter.class)
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    private void writeProblem(HttpServletResponse response,
                              int status, String code, String detail, String instance) throws IOException {
        String title = status == 401 ? "Unauthorized" : "Forbidden";
        String json = "{\"type\":\"about:blank\",\"title\":\"" + escape(title)
                + "\",\"status\":" + status
                + ",\"detail\":\"" + escape(detail)
                + "\",\"instance\":\"" + escape(instance)
                + "\",\"code\":\"" + escape(code) + "\"}";
        String traceId = MDC.get("traceId");
        if (traceId != null) {
            json = json.substring(0, json.length() - 1) + ",\"traceId\":\"" + escape(traceId) + "\"}";
        }
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json);
    }

    private String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }
}
