package io.lolance.security;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IntrospectApiKeyVerifierTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void validKeyIsCachedAnd401UsesNegativeCache() throws IOException {
        UUID playerId = UUID.randomUUID();
        AtomicInteger calls = new AtomicInteger(0);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/me", exchange -> {
            calls.incrementAndGet();
            String key = exchange.getRequestHeaders().getFirst("X-API-Key");
            byte[] body;
            int status;
            if ("good-key".equals(key)) {
                status = 200;
                body = ("{\"playerId\":\"" + playerId + "\",\"displayName\":\"Alice\",\"kind\":\"HUMAN\"}")
                        .getBytes(StandardCharsets.UTF_8);
            } else {
                status = 401;
                body = "{\"title\":\"Unauthorized\"}".getBytes(StandardCharsets.UTF_8);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        var verifier = newVerifier("http://localhost:" + server.getAddress().getPort());

        assertThat(verifier.verify("good-key")).contains(new PlayerPrincipal(playerId, "Alice", "HUMAN"));
        assertThat(verifier.verify("good-key")).contains(new PlayerPrincipal(playerId, "Alice", "HUMAN"));
        assertThat(calls.get()).isEqualTo(1);

        assertThat(verifier.verify("bad-key")).isEmpty();
        assertThat(verifier.verify("bad-key")).isEmpty();
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void backend500ThrowsUnavailableAndDoesNotPoisonCache() throws IOException {
        UUID playerId = UUID.randomUUID();
        AtomicInteger statusToReturn = new AtomicInteger(500);
        AtomicInteger calls = new AtomicInteger(0);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/me", exchange -> {
            calls.incrementAndGet();
            int status = statusToReturn.get();
            byte[] body = status == 200
                    ? ("{\"playerId\":\"" + playerId + "\",\"displayName\":\"Bob\",\"kind\":\"HUMAN\"}").getBytes(StandardCharsets.UTF_8)
                    : "{\"title\":\"Error\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        var verifier = newVerifier("http://localhost:" + server.getAddress().getPort());

        assertThatThrownBy(() -> verifier.verify("flaky-key"))
                .isInstanceOf(AuthBackendUnavailableException.class);
        assertThat(calls.get()).isEqualTo(1);

        // Backend recovers -> immediate retry succeeds (not poisoned in negative cache)
        statusToReturn.set(200);
        assertThat(verifier.verify("flaky-key")).contains(new PlayerPrincipal(playerId, "Bob", "HUMAN"));
        assertThat(calls.get()).isEqualTo(2);
    }

    private static SecurityStarterConfig.IntrospectApiKeyVerifier newVerifier(String baseUrl) {
        var props = new SecurityStarterProperties(
                new SecurityStarterProperties.ApiKey("introspect", baseUrl, true, Duration.ofSeconds(60)),
                "internal",
                "admin",
                new SecurityStarterProperties.Cors(List.of("*"))
        );
        return new SecurityStarterConfig.IntrospectApiKeyVerifier(props, RestClient.builder());
    }
}
