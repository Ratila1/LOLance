package com.idfinance.bff.core.util;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import org.springframework.graphql.server.WebGraphQlInterceptor;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.graphql.server.WebGraphQlResponse;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.Map;

@Component
public class AuthContextInterceptor implements WebGraphQlInterceptor {

    @Override
    public Mono<WebGraphQlResponse> intercept(WebGraphQlRequest request, Chain chain) {
        String bearer = request.getHeaders().getFirst("Authorization");
        String apiKey = request.getHeaders().getFirst("X-API-Key");
        AuthContext authContext = new AuthContext(bearer, apiKey);
        request.configureExecutionInput((_, builder) ->
                builder.graphQLContext(Map.of("authContext", authContext)).build()
        );
        return chain.next(request);
    }
}