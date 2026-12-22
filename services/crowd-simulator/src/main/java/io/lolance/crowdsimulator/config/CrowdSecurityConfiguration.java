package io.lolance.crowdsimulator.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import static java.nio.charset.StandardCharsets.UTF_8;

@Configuration(proxyBeanMethods = false)
class CrowdSecurityConfiguration {
    /**
     * Leaves health and API documentation open and protects administrative requests with the configured
     * token.
     */
    @Bean
    SecurityFilterChain security(HttpSecurity http, @Value("${ADMIN_TOKEN:}") String secret) throws Exception {
        byte[] expected = secret.getBytes(UTF_8);
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> unauthorized(response))
                        .accessDeniedHandler((request, response, error) -> unauthorized(response)))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**",
                                "/actuator/prometheus", "/swagger-ui.html", "/swagger-ui/**",
                                "/v3/api-docs", "/v3/api-docs/**").permitAll()
                        .requestMatchers("/admin/**").access((authn, context) -> {
                            String token = context.getRequest().getHeader("X-Admin-Token");
                            return new AuthorizationDecision(!secret.isBlank() && token != null
                                    && MessageDigest.isEqual(expected, token.getBytes(UTF_8)));
                        })
                        .anyRequest().denyAll())
                .build();
    }

    private static void unauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(401);
        response.setContentType("application/problem+json");
        response.getWriter().write("""
                {"title":"Unauthorized","status":401,"code":"UNAUTHORIZED","traceId":"%s"}
                """.formatted(UUID.randomUUID()));
    }
}
