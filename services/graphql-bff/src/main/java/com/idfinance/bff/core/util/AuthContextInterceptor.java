package com.idfinance.bff.core.util;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import org.springframework.graphql.server.WebGraphQlInterceptor;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.graphql.server.WebGraphQlResponse;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.Map;

@Component
public class AuthContextInterceptor implements WebGraphQlInterceptor {

    private static final String AUTHORIZATION = "Authorization";
    private static final String API_KEY = "X-API-Key";
    private static final String ADMIN_TOKEN = "X-Admin-Token";
    private static final String INTERNAL_TOKEN = "X-Internal-Token";

    @Override
    public Mono<WebGraphQlResponse> intercept(WebGraphQlRequest request, Chain chain) {
        Map<String, Object> context = new HashMap<>();
        context.put("authContext", new AuthContext(
                request.getHeaders().getFirst(AUTHORIZATION),
                request.getHeaders().getFirst(API_KEY)
        ));
        putIfPresent(request, context, ADMIN_TOKEN, "adminToken");
        putIfPresent(request, context, INTERNAL_TOKEN, "internalToken");
        request.configureExecutionInput((_, builder) -> builder.graphQLContext(context).build());
        return chain.next(request);
    }

    private static void putIfPresent(WebGraphQlRequest request, Map<String, Object> context,
                                     String headerName, String contextKey) {
        String value = request.getHeaders().getFirst(headerName);
        if (value != null && !value.isBlank()) {
            context.put(contextKey, value);
        }
    }
}
