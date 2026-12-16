package com.idfinance.bff.core.util;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionResolverTest {

    private final ApiExceptionResolver resolver = new ApiExceptionResolver(new ObjectMapper());

    @Test
    void clientErrorProducesProblemDetailsInExchangeApiException() {
        ClientResponse response = ClientResponse.create(HttpStatus.BAD_REQUEST)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .body("""
                        {"type":"https://errors.example.com/invalid-ticker",
                         "title":"Invalid ticker","detail":"Ticker must not be blank",
                         "instance":"/api/orders","code":"BAD_REQUEST","traceId":"trace-4xx","status":400}
                        """)
                .build();

        Throwable thrown = resolver.toExchangeApiException(response).block();

        assertThat(thrown).isInstanceOfSatisfying(ExchangeApiException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(400);
            assertThat(ex.getType()).isEqualTo("https://errors.example.com/invalid-ticker");
            assertThat(ex.getTitle()).isEqualTo("Invalid ticker");
            assertThat(ex.getCode()).isEqualTo("BAD_REQUEST");
            assertThat(ex.getMessage()).isEqualTo("Ticker must not be blank");
            assertThat(ex.getDetail()).isEqualTo("Ticker must not be blank");
            assertThat(ex.getInstance()).isEqualTo("/api/orders");
            assertThat(ex.getTraceId()).isEqualTo("trace-4xx");
            assertThat(ex.getExtensions())
                    .containsEntry("type", "https://errors.example.com/invalid-ticker")
                    .containsEntry("title", "Invalid ticker")
                    .containsEntry("status", 400)
                    .containsEntry("detail", "Ticker must not be blank")
                    .containsEntry("instance", "/api/orders")
                    .containsEntry("httpStatus", 400)
                    .containsEntry("code", "BAD_REQUEST")
                    .containsEntry("traceId", "trace-4xx");
        });
        assertThat(thrown).isNotInstanceOf(TransientUpstreamException.class);
    }

    @Test
    void clientErrorRateLimitHeadersArePreserved() {
        ClientResponse response = ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", "30")
                .header("X-RateLimit-Limit", "100")
                .header("X-RateLimit-Remaining", "0")
                .body("{\"title\":\"Too many requests\",\"code\":\"RATE_LIMITED\"}")
                .build();

        Throwable thrown = resolver.toExchangeApiException(response).block();

        assertThat(thrown).isInstanceOfSatisfying(ExchangeApiException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(429);
            assertThat(ex.getCode()).isEqualTo("RATE_LIMITED");
            assertThat(ex.getExtensions())
                    .containsEntry("type", "about:blank")
                    .containsEntry("title", "Too many requests")
                    .containsEntry("status", 429)
                    .containsEntry("httpStatus", 429)
                    .containsEntry("retryAfter", java.util.List.of("30"))
                    .containsEntry("rateLimitLimit", java.util.List.of("100"))
                    .containsEntry("rateLimitRemaining", java.util.List.of("0"));
        });
    }

    @Test
    void serverErrorPassesThroughUpstreamProblemDetails() {
        ClientResponse response = ClientResponse.create(HttpStatus.BAD_GATEWAY)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .body("""
                        {"type":"https://errors.example.com/upstream-failure",
                         "title":"Upstream failure",
                         "detail":"Upstream database unavailable",
                         "instance":"/api/memes/STONKS",
                         "code":"STORAGE_ERROR","traceId":"trace-5xx","status":502}
                        """)
                .build();

        Throwable thrown = resolver.toExchangeApiException(response).block();

        assertThat(thrown).isInstanceOfSatisfying(ExchangeApiException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(502);
            assertThat(ex.getType()).isEqualTo("https://errors.example.com/upstream-failure");
            assertThat(ex.getTitle()).isEqualTo("Upstream failure");
            assertThat(ex.getDetail()).isEqualTo("Upstream database unavailable");
            assertThat(ex.getInstance()).isEqualTo("/api/memes/STONKS");
            assertThat(ex.getCode()).isEqualTo("STORAGE_ERROR");
            assertThat(ex.getTraceId()).isEqualTo("trace-5xx");
            assertThat(ex.getMessage()).isEqualTo("Upstream database unavailable");
            assertThat(ex.getExtensions())
                    .containsEntry("type", "https://errors.example.com/upstream-failure")
                    .containsEntry("title", "Upstream failure")
                    .containsEntry("status", 502)
                    .containsEntry("detail", "Upstream database unavailable")
                    .containsEntry("instance", "/api/memes/STONKS")
                    .containsEntry("httpStatus", 502)
                    .containsEntry("code", "STORAGE_ERROR")
                    .containsEntry("traceId", "trace-5xx");
        });
        assertThat(thrown).isNotInstanceOf(TransientUpstreamException.class);
    }

    @Test
    void serverErrorWithNonJsonBodyStillProducesExchangeApiException() {
        ClientResponse response = ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                .body("upstream service unavailable")
                .build();

        Throwable thrown = resolver.toExchangeApiException(response).block();

        assertThat(thrown).isInstanceOfSatisfying(ExchangeApiException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(503);
            assertThat(ex.getTitle()).isEqualTo("HTTP 503");
            assertThat(ex.getDetail()).isEqualTo("upstream service unavailable");
            assertThat(ex.getCode()).isNull();
            assertThat(ex.getTraceId()).isNull();
            assertThat(ex.getExtensions())
                    .containsEntry("type", "about:blank")
                    .containsEntry("title", "HTTP 503")
                    .containsEntry("status", 503)
                    .containsEntry("detail", "upstream service unavailable")
                    .containsEntry("httpStatus", 503)
                    .doesNotContainKey("code")
                    .doesNotContainKey("traceId");
        });
        assertThat(thrown).isNotInstanceOf(TransientUpstreamException.class);
    }
}
