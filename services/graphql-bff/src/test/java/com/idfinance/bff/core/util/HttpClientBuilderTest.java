package com.idfinance.bff.core.util;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpClientBuilderTest {

    private HttpClientBuilder builder;
    private HttpServer server;
    private int serverPort;

    @BeforeEach
    void setUp() throws IOException {
        builder = new HttpClientBuilder(new ApiExceptionResolver(new ObjectMapper()));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/bad", exchange -> respond(exchange, 400, """
                {"title":"Invalid ticker","detail":"Ticker must not be blank",
                 "code":"BAD_REQUEST","traceId":"trace-4xx","status":400}
                """));
        server.createContext("/failure", exchange -> respond(exchange, 500, """
                {"title":"Internal secret failure",
                 "detail":"Database at internal-secret-host:5432 failed",
                 "code":"INTERNAL_ERROR","traceId":"trace-5xx","status":500}
                """));
        server.createContext("/ok", exchange -> respond(exchange, 200, "{\"status\":\"ok\"}"));
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        serverPort = server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void clientErrorIsPreservedAsExchangeApiException() {
        ProbeClient client = builder.createHttpClient(baseUrl(), ProbeClient.class);

        assertThatThrownBy(client::bad)
                .isInstanceOfSatisfying(ExchangeApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getCode()).isEqualTo("BAD_REQUEST");
                    assertThat(ex.getMessage()).isEqualTo("Ticker must not be blank");
                    assertThat(ex.getTraceId()).isEqualTo("trace-4xx");
                    assertThat(ex.getExtensions())
                            .containsEntry("httpStatus", 400)
                            .containsEntry("code", "BAD_REQUEST")
                            .containsEntry("traceId", "trace-4xx");
                })
                .isNotInstanceOf(TransientUpstreamException.class);
    }

    @Test
    void serverErrorIsTranslatedToUnavailableTransientException() {
        ProbeClient client = builder.createHttpClient(baseUrl(), ProbeClient.class);

        assertThatThrownBy(client::failure)
                .isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
                    assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.UNAVAILABLE);
                    assertThat(ex.getHttpStatus()).isEqualTo(503);
                    assertThat(ex.getCode()).isEqualTo("UPSTREAM_UNAVAILABLE");
                    assertThat(ex.getMessage()).isEqualTo("Upstream service is unavailable");
                    assertThat(ex.getTraceId()).isEqualTo("trace-5xx");
                    assertThat(ex.getMessage()).doesNotContain("internal-secret-host");
                    assertThat(ex.getExtensions())
                            .containsEntry("type", "about:blank")
                            .containsEntry("title", "Service Unavailable")
                            .containsEntry("status", 503)
                            .containsEntry("detail", "Upstream service is unavailable")
                            .containsEntry("httpStatus", 503)
                            .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                            .containsEntry("traceId", "trace-5xx")
                            .doesNotContainValue("Database at internal-secret-host:5432 failed")
                            .doesNotContainValue("Internal secret failure");
                });
    }

    @Test
    void connectionFailureIsTranslatedToUnavailableTransientException() throws IOException {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }
        ProbeClient client = builder.createHttpClient(
                "http://127.0.0.1:" + unusedPort,
                ProbeClient.class,
                Duration.ofMillis(500),
                Duration.ofSeconds(2)
        );

        assertThatThrownBy(client::ok)
                .isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
                    assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.UNAVAILABLE);
                    assertThat(ex.getHttpStatus()).isEqualTo(503);
                    assertThat(ex.getCode()).isEqualTo("UPSTREAM_UNAVAILABLE");
                    assertThat(ex.getMessage()).isEqualTo("Upstream service is unavailable");
                    assertThat(ex.getMessage()).doesNotContain("127.0.0.1");
                    assertThat(ex.getCause()).isInstanceOf(ResourceAccessException.class);
                    assertThat(ex.getExtensions())
                            .containsEntry("type", "about:blank")
                            .containsEntry("title", "Service Unavailable")
                            .containsEntry("status", 503)
                            .containsEntry("detail", "Upstream service is unavailable")
                            .containsEntry("httpStatus", 503)
                            .containsEntry("code", "UPSTREAM_UNAVAILABLE");
                });
    }

    @Test
    void timeoutCauseTypesAreClassifiedAsTimeout() {
        assertThat(classify(new TimeoutException("timed out")))
                .isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
                    assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.TIMEOUT);
                    assertThat(ex.getHttpStatus()).isEqualTo(504);
                    assertThat(ex.getCode()).isEqualTo("UPSTREAM_TIMEOUT");
                    assertThat(ex.getMessage()).isEqualTo("Upstream request timed out");
                });
        assertThat(classify(new SocketTimeoutException("read timed out")))
                .isInstanceOfSatisfying(TransientUpstreamException.class,
                        ex -> assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.TIMEOUT));
        assertThat(classify(new HttpTimeoutException("request timed out")))
                .isInstanceOfSatisfying(TransientUpstreamException.class,
                        ex -> assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.TIMEOUT));
        assertThat(classify(new HttpConnectTimeoutException("connect timed out")))
                .isInstanceOfSatisfying(TransientUpstreamException.class,
                        ex -> assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.TIMEOUT));
    }

    @Test
    void timeoutCauseInsideResourceAccessExceptionIsClassifiedAsTimeout() {
        ResourceAccessException wrapper = new ResourceAccessException(
                "I/O error on GET request for \"http://internal-secret-host:8082/api/memes\": timed out",
                new HttpTimeoutException("timed out"));

        assertThat(HttpClientBuilder.translateTransientFailure(wrapper))
                .isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
                    assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.TIMEOUT);
                    assertThat(ex.getHttpStatus()).isEqualTo(504);
                    assertThat(ex.getCode()).isEqualTo("UPSTREAM_TIMEOUT");
                    assertThat(ex.getCause()).isSameAs(wrapper);
                    assertThat(ex.getMessage()).doesNotContain("internal-secret-host");
                });
    }

    @Test
    void connectionFailureInsideResourceAccessExceptionIsClassifiedAsUnavailable() {
        ResourceAccessException wrapper = new ResourceAccessException(
                "I/O error on GET request for \"http://internal-secret-host:8082/api/memes\"",
                new ConnectException("Connection refused"));

        assertThat(HttpClientBuilder.translateTransientFailure(wrapper))
                .isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
                    assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.UNAVAILABLE);
                    assertThat(ex.getHttpStatus()).isEqualTo(503);
                    assertThat(ex.getCode()).isEqualTo("UPSTREAM_UNAVAILABLE");
                    assertThat(ex.getCause()).isSameAs(wrapper);
                });
    }

    @Test
    void existingAndIntentionalExceptionsAreLeftUnchanged() {
        ExchangeApiException apiException = new ExchangeApiException(
                400, "BAD_REQUEST", "Bad request", null, null, new HttpHeaders());
        TransientUpstreamException transientException = TransientUpstreamException.timeout(null);
        IllegalStateException intentionalException = new IllegalStateException("intentional");

        assertThat(HttpClientBuilder.translateTransientFailure(apiException)).isSameAs(apiException);
        assertThat(HttpClientBuilder.translateTransientFailure(transientException)).isSameAs(transientException);
        assertThat(HttpClientBuilder.translateTransientFailure(intentionalException))
                .isSameAs(intentionalException);
    }

    private Throwable classify(Throwable cause) {
        return HttpClientBuilder.translateTransientFailure(cause);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + serverPort;
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    @org.springframework.web.service.annotation.HttpExchange
    interface ProbeClient {

        @GetExchange("/bad")
        Map<String, Object> bad();

        @GetExchange("/failure")
        Map<String, Object> failure();

        @GetExchange("/ok")
        Map<String, Object> ok();
    }
}
