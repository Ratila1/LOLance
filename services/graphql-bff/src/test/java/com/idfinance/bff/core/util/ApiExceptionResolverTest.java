package com.idfinance.bff.core.util;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class ApiExceptionResolverTest {

    private final ApiExceptionResolver resolver = new ApiExceptionResolver(new ObjectMapper());

    @Test
    void clientErrorProducesProblemDetailsInExchangeApiException() {
        MockClientHttpResponse response = response(
                HttpStatus.BAD_REQUEST,
                MediaType.APPLICATION_PROBLEM_JSON,
                """
                {"type":"https://errors.example.com/invalid-ticker",
                 "title":"Invalid ticker","detail":"Ticker must not be blank",
                 "instance":"/api/orders","code":"BAD_REQUEST","traceId":"trace-4xx","status":400}
                """
        );

        Throwable thrown = catchThrowable(
                () -> resolver.toExchangeApiException(null, response));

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
        MockClientHttpResponse response = response(
                HttpStatus.TOO_MANY_REQUESTS,
                MediaType.APPLICATION_PROBLEM_JSON,
                "{\"title\":\"Too many requests\",\"code\":\"RATE_LIMITED\"}"
        );
        response.getHeaders().add("Retry-After", "30");
        response.getHeaders().add("X-RateLimit-Limit", "100");
        response.getHeaders().add("X-RateLimit-Remaining", "0");

        Throwable thrown = catchThrowable(
                () -> resolver.toExchangeApiException(null, response));

        assertThat(thrown).isInstanceOfSatisfying(ExchangeApiException.class, ex -> {
            assertThat(ex.getStatus()).isEqualTo(429);
            assertThat(ex.getCode()).isEqualTo("RATE_LIMITED");
            assertThat(ex.getExtensions())
                    .containsEntry("type", "about:blank")
                    .containsEntry("title", "Too many requests")
                    .containsEntry("status", 429)
                    .containsEntry("httpStatus", 429)
                    .containsEntry("retryAfter", List.of("30"))
                    .containsEntry("rateLimitLimit", List.of("100"))
                    .containsEntry("rateLimitRemaining", List.of("0"));
        });
    }

    @Test
    void serverErrorProducesSanitizedTransientExceptionWithTraceId() {
        MockClientHttpResponse response = response(
                HttpStatus.BAD_GATEWAY,
                MediaType.APPLICATION_PROBLEM_JSON,
                """
                {"type":"https://errors.example.com/upstream-failure",
                 "title":"Upstream failure",
                 "detail":"Upstream database unavailable",
                 "instance":"/api/memes/STONKS",
                 "code":"STORAGE_ERROR","traceId":"trace-5xx","status":502}
                """
        );

        Throwable thrown = catchThrowable(
                () -> resolver.toExchangeApiException(null, response));

        assertThat(thrown).isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
            assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.UNAVAILABLE);
            assertThat(ex.getHttpStatus()).isEqualTo(503);
            assertThat(ex.getCode()).isEqualTo("UPSTREAM_UNAVAILABLE");
            assertThat(ex.getTraceId()).isEqualTo("trace-5xx");
            assertThat(ex.getMessage()).isEqualTo("Upstream service is unavailable");
            assertThat(ex.getCause()).isNull();
            assertThat(ex.getExtensions())
                    .containsEntry("type", "about:blank")
                    .containsEntry("title", "Service Unavailable")
                    .containsEntry("status", 503)
                    .containsEntry("detail", "Upstream service is unavailable")
                    .containsEntry("httpStatus", 503)
                    .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                    .containsEntry("traceId", "trace-5xx")
                    .doesNotContainValue("Upstream database unavailable")
                    .doesNotContainValue("STORAGE_ERROR")
                    .doesNotContainValue("/api/memes/STONKS")
                    .doesNotContainValue("https://errors.example.com/upstream-failure");
        });
        assertThat(thrown).isNotInstanceOf(ExchangeApiException.class);
    }

    @Test
    void serverErrorWithNonJsonBodyDoesNotExposeRawBody() {
        MockClientHttpResponse response = response(
                HttpStatus.SERVICE_UNAVAILABLE,
                MediaType.TEXT_PLAIN,
                "database at internal-secret-host:5432 failed"
        );

        Throwable thrown = catchThrowable(
                () -> resolver.toExchangeApiException(null, response));

        assertThat(thrown).isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
            assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.UNAVAILABLE);
            assertThat(ex.getHttpStatus()).isEqualTo(503);
            assertThat(ex.getCode()).isEqualTo("UPSTREAM_UNAVAILABLE");
            assertThat(ex.getTraceId()).isNull();
            assertThat(ex.getMessage()).isEqualTo("Upstream service is unavailable");
            assertThat(ex.getMessage()).doesNotContain("internal-secret-host");
            assertThat(ex.getExtensions())
                    .containsEntry("status", 503)
                    .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                    .doesNotContainKey("traceId")
                    .doesNotContainValue("database at internal-secret-host:5432 failed");
        });
        assertThat(thrown).isNotInstanceOf(ExchangeApiException.class);
    }

    @Test
    void serverErrorWithEmptyBodyProducesSanitizedTransientException() {
        MockClientHttpResponse response = response(
                HttpStatus.INTERNAL_SERVER_ERROR,
                MediaType.APPLICATION_PROBLEM_JSON,
                ""
        );

        Throwable thrown = catchThrowable(
                () -> resolver.toExchangeApiException(null, response));

        assertThat(thrown).isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
            assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.UNAVAILABLE);
            assertThat(ex.getHttpStatus()).isEqualTo(503);
            assertThat(ex.getCode()).isEqualTo("UPSTREAM_UNAVAILABLE");
            assertThat(ex.getTraceId()).isNull();
            assertThat(ex.getMessage()).isEqualTo("Upstream service is unavailable");
            assertThat(ex.getExtensions())
                    .containsEntry("title", "Service Unavailable")
                    .containsEntry("status", 503)
                    .containsEntry("detail", "Upstream service is unavailable")
                    .doesNotContainKey("traceId");
        });
        assertThat(thrown).isNotInstanceOf(ExchangeApiException.class);
    }

    @Test
    void gatewayTimeoutProducesTransientTimeoutException() {
        MockClientHttpResponse response = response(
                HttpStatus.GATEWAY_TIMEOUT,
                MediaType.APPLICATION_PROBLEM_JSON,
                "{\"traceId\":\"trace-504\"}"
        );

        Throwable thrown = catchThrowable(
                () -> resolver.toExchangeApiException(null, response));

        assertThat(thrown).isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
            assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.TIMEOUT);
            assertThat(ex.getHttpStatus()).isEqualTo(504);
            assertThat(ex.getCode()).isEqualTo("UPSTREAM_TIMEOUT");
            assertThat(ex.getTraceId()).isEqualTo("trace-504");
        });
    }

    private static MockClientHttpResponse response(HttpStatus status, MediaType contentType, String body) {
        MockClientHttpResponse response = new MockClientHttpResponse(
                body.getBytes(StandardCharsets.UTF_8), status);
        response.getHeaders().setContentType(contentType);
        return response;
    }
}
