package com.idfinance.bff.core.util;

import org.junit.jupiter.api.Test;
import org.springframework.graphql.server.WebGraphQlInterceptor;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.graphql.server.WebGraphQlResponse;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class GraphQlExecutionOffloadInterceptorTest {

    @Test
    void executesChainOnBoundedElasticScheduler() {
        GraphQlExecutionOffloadInterceptor interceptor = new GraphQlExecutionOffloadInterceptor();
        WebGraphQlRequest request = mock(WebGraphQlRequest.class);
        WebGraphQlResponse response = mock(WebGraphQlResponse.class);
        AtomicReference<String> executionThread = new AtomicReference<>();

        WebGraphQlInterceptor.Chain chain = ignored -> Mono.fromCallable(() -> {
            executionThread.set(Thread.currentThread().getName());
            return response;
        });

        WebGraphQlResponse result = interceptor.intercept(request, chain)
                .block(Duration.ofSeconds(2));

        assertThat(result).isSameAs(response);
        assertThat(executionThread.get()).contains("boundedElastic");
        assertThat(executionThread.get()).isNotEqualTo(Thread.currentThread().getName());
    }
}
