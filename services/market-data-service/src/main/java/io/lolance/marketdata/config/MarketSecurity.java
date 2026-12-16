package io.lolance.marketdata.config;

import io.netty.handler.timeout.WriteTimeoutHandler;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.reactor.netty.NettyReactiveWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import static java.nio.charset.StandardCharsets.UTF_8;

@Configuration(proxyBeanMethods = false)
class MarketSecurity {
    @Bean
    WebServerFactoryCustomizer<NettyReactiveWebServerFactory> streamTimeout() {
        return factory -> factory.addServerCustomizers(server -> server.doOnConnection(
                connection -> connection.addHandlerLast(new WriteTimeoutHandler(30))));
    }

    @Bean
    SecurityWebFilterChain security(ServerHttpSecurity http, WebClient.Builder builder,
                                    @Value("${market.exchange-url}") String exchange,
                                    @Value("${ADMIN_TOKEN:}") String secret,
                                    @Value("${lolance.security.api-key.require:false}") boolean requireKey) {
        byte[] expected = secret.getBytes(UTF_8);
        var api = builder.baseUrl(exchange).build();
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .requestCache(ServerHttpSecurity.RequestCacheSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, error) -> unauthorized(request))
                        .accessDeniedHandler((request, error) -> unauthorized(request)))
                .authorizeExchange(auth -> auth
                        .pathMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**",
                                "/actuator/prometheus", "/webjars/**", "/swagger-ui.html", "/swagger-ui/**",
                                "/v3/api-docs", "/v3/api-docs/**").permitAll()
                        .pathMatchers(HttpMethod.POST, "/admin/leaderboard/reconcile").access((principal, ctx) -> {
                            String token = ctx.getExchange().getRequest().getHeaders().getFirst("X-Admin-Token");
                            return Mono.just(new AuthorizationDecision(!secret.isBlank() && token != null
                                    && MessageDigest.isEqual(expected, token.getBytes(UTF_8))));
                        })
                        .pathMatchers(HttpMethod.GET, "/api/**").access((principal, ctx) -> {
                            String key = ctx.getExchange().getRequest().getHeaders().getFirst("X-API-Key");
                            if (!requireKey || key == null || key.isBlank()) {
                                return Mono.just(new AuthorizationDecision(!requireKey));
                            }
                            return api.get().uri("/api/me").header("X-API-Key", key)
                                    .exchangeToMono(response -> Mono.<AuthorizationResult>just(new AuthorizationDecision(
                                            response.statusCode().value() == 200)))
                                    .timeout(Duration.ofSeconds(2)).onErrorReturn(new AuthorizationDecision(false));
                        })
                        .anyExchange().denyAll())
                .build();
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        byte[] body = """
                {"title":"Unauthorized","status":401,"code":"UNAUTHORIZED","traceId":"%s"}
                """.formatted(UUID.randomUUID()).getBytes(UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }
}
