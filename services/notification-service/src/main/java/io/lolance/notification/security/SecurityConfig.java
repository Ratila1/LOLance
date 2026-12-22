package io.lolance.notification.security;

import io.lolance.security.ApiKeyAuthenticationFilter;
import io.lolance.security.ProblemAccessDeniedHandler;
import io.lolance.security.ProblemAuthenticationEntryPoint;
import io.lolance.security.SecurityStarterProperties;
import io.lolance.security.StaticTokenFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final ApiKeyAuthenticationFilter apiKeyFilter;
    private final StaticTokenFilter staticTokenFilter;
    private final ProblemAuthenticationEntryPoint entryPoint;
    private final ProblemAccessDeniedHandler deniedHandler;
    private final SecurityStarterProperties securityProperties;

    public SecurityConfig(ApiKeyAuthenticationFilter apiKeyFilter,
                          StaticTokenFilter staticTokenFilter,
                          ProblemAuthenticationEntryPoint entryPoint,
                          ProblemAccessDeniedHandler deniedHandler,
                          SecurityStarterProperties securityProperties) {
        this.apiKeyFilter = apiKeyFilter;
        this.staticTokenFilter = staticTokenFilter;
        this.entryPoint = entryPoint;
        this.deniedHandler = deniedHandler;
        this.securityProperties = securityProperties;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        var source = new UrlBasedCorsConfigurationSource();
        List<String> origins = securityProperties.cors() != null && securityProperties.cors().allowedOrigins() != null
                ? securityProperties.cors().allowedOrigins().stream()
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .toList()
                : List.of();
        if (!origins.isEmpty()) {
            var config = new CorsConfiguration();
            config.setAllowedOrigins(origins);
            config.setAllowedMethods(List.of("GET", "POST", "DELETE", "OPTIONS"));
            config.setAllowedHeaders(List.of("Authorization", "X-API-Key", "X-Admin-Token", "Content-Type", "traceparent"));
            config.setAllowCredentials(false);
            source.registerCorsConfiguration("/**", config);
        }
        return source;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, CorsConfigurationSource corsConfigurationSource) throws Exception {
        return http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(httpBasic -> httpBasic.disable())
                .formLogin(form -> form.disable())
                .addFilterBefore(staticTokenFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(apiKeyFilter, StaticTokenFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/prometheus",
                                "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        .requestMatchers("/internal/**").hasRole("INTERNAL")
                        .requestMatchers("/api/**").hasAnyRole("PLAYER", "MARKET_MAKER")
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler))
                .build();
    }
}