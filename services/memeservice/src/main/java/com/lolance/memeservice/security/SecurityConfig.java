package com.lolance.memeservice.security;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.client.RestClient;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

    private static final List<String> ALLOWED_METHODS = List.of("GET", "POST", "PUT", "DELETE", "OPTIONS");
    private static final List<String> ALLOWED_HEADERS = List.of(
        "Content-Type",
        ApiKeyAuthenticationFilter.API_KEY_HEADER,
        StaticTokenFilter.INTERNAL_TOKEN_HEADER,
        StaticTokenFilter.ADMIN_TOKEN_HEADER
    );

    private StaticTokenFilter createStaticTokenFilter(SecurityProperties properties) {
        return new StaticTokenFilter(properties.internalToken(), properties.adminToken());
    }

    @Bean
    ApiKeyVerifier apiKeyVerifier(SecurityProperties properties, RestClient.Builder restClientBuilder) {
        String mode = properties.apiKey().mode();
        return switch (mode) {
            case "introspect" -> {
                var factory = new SimpleClientHttpRequestFactory();
                factory.setConnectTimeout((int) Duration.ofSeconds(2).toMillis());
                factory.setReadTimeout((int) Duration.ofSeconds(5).toMillis());
                RestClient client = restClientBuilder
                    .baseUrl(properties.apiKey().exchangeUrl())
                    .requestFactory(factory)
                    .build();
                yield new IntrospectApiKeyVerifier(client, properties.apiKey().cacheTtl());
            }
            case "disabled" -> apiKey -> Optional.empty();
            default -> throw new IllegalStateException("Unknown lolance.security.api-key.mode: " + mode);
        };
    }

    private ApiKeyAuthenticationFilter createApiKeyAuthenticationFilter(ApiKeyVerifier verifier) {
        return new ApiKeyAuthenticationFilter(verifier);
    }

    @Bean
    ProblemResponseWriter problemResponseWriter(ObjectMapper objectMapper) {
        return new ProblemResponseWriter(objectMapper);
    }

    @Bean
    ProblemAuthenticationEntryPoint problemAuthenticationEntryPoint(ProblemResponseWriter writer) {
        return new ProblemAuthenticationEntryPoint(writer);
    }

    @Bean
    ProblemAccessDeniedHandler problemAccessDeniedHandler(ProblemResponseWriter writer) {
        return new ProblemAccessDeniedHandler(writer);
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(SecurityProperties properties) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        List<String> origins = properties.cors().allowedOrigins();
        if (!origins.isEmpty()) {
            CorsConfiguration config = new CorsConfiguration();
            config.setAllowedOrigins(origins);
            config.setAllowedMethods(ALLOWED_METHODS);
            config.setAllowedHeaders(ALLOWED_HEADERS);
            source.registerCorsConfiguration("/**", config);
        }
        return source;
    }

    @Bean
    SecurityFilterChain securityFilterChain(
        HttpSecurity http,
        SecurityProperties securityProperties,
        ApiKeyVerifier apiKeyVerifier,
        ProblemAuthenticationEntryPoint authenticationEntryPoint,
        ProblemAccessDeniedHandler accessDeniedHandler,
        CorsConfigurationSource corsConfigurationSource,
        @Value("${meme.reactions.require-token:true}") boolean requireReactionToken
    ) throws Exception {
        StaticTokenFilter staticTokenFilter = createStaticTokenFilter(securityProperties);
        ApiKeyAuthenticationFilter apiKeyAuthenticationFilter = createApiKeyAuthenticationFilter(apiKeyVerifier);

        return http
            .cors(cors -> cors.configurationSource(corsConfigurationSource))
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .headers(headers -> headers
                .frameOptions(HeadersConfigurer.FrameOptionsConfig::deny)
                .contentTypeOptions(Customizer.withDefaults())
                .cacheControl(Customizer.withDefaults()))
            .addFilterBefore(staticTokenFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(apiKeyAuthenticationFilter, StaticTokenFilter.class)
            .authorizeHttpRequests(auth -> {
                auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                    .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info", "/actuator/prometheus")
                        .permitAll()
                    .requestMatchers("/swagger-ui/**", "/v3/api-docs/**", "/swagger-ui.html").permitAll()
                    .requestMatchers("/admin/**").hasRole("ADMIN")
                    .requestMatchers("/internal/**").hasRole("INTERNAL")
                    .requestMatchers(HttpMethod.GET, "/api/memes/**", "/api/news", "/api/news/**", "/api/v1/memes/**")
                        .permitAll();

                if (requireReactionToken) {
                    auth.requestMatchers(HttpMethod.POST, "/api/memes/*/reactions", "/api/v1/memes/*/reactions")
                        .hasRole("INTERNAL");
                } else {
                    auth.requestMatchers(HttpMethod.POST, "/api/memes/*/reactions", "/api/v1/memes/*/reactions")
                        .permitAll();
                }

                auth.requestMatchers(HttpMethod.POST, "/api/v1/memes/*/comments")
                        .hasAnyRole("PLAYER", "MARKET_MAKER", "INTERNAL", "ADMIN")
                    .requestMatchers(HttpMethod.POST, "/api/v1/memes/ingest", "/api/v1/memes")
                        .hasAnyRole("INTERNAL", "ADMIN")
                    .requestMatchers(HttpMethod.DELETE, "/api/v1/memes/*")
                        .hasAnyRole("INTERNAL", "ADMIN")
                    .anyRequest().denyAll();
            })
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(authenticationEntryPoint)
                .accessDeniedHandler(accessDeniedHandler))
            .build();
    }
}
