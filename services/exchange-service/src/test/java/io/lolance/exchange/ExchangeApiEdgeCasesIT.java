package io.lolance.exchange;

import io.lolance.exchange.api.error.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.jooq.DSLContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "exchange.security.admin-token=test-admin-token-test-token-1234567890",
                "exchange.security.internal-token=test-internal-token-test-token-123456789",
                "exchange.security.jwt.secret=test-secret-test-secret-test-secret-32",
                "exchange.security.jwt.issuer=test-issuer",
                "exchange.security.jwt.ttl-seconds=3600",
                "exchange.security.api-key-env=test",
                "exchange.mail.base-url=http://localhost:8081",
                "exchange.bootstrap.initial-balance-minor=1000000",
                "spring.mail.host=localhost",
                "spring.mail.port=1025"
        })
class ExchangeApiEdgeCasesIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @LocalServerPort
    int port;

    @Autowired
    DSLContext dsl;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void unauthorizedReturnsProblemFormat() throws Exception {
        Resp r = get("/api/portfolio", Map.of());
        assertThat(r.status).isEqualTo(401);
        Map<String, Object> b = r.map();
        assertThat(b.get("code")).isEqualTo("UNAUTHORIZED");
        assertThat(b.get("status")).isEqualTo(401);
    }

    @Test
    void internalWithoutTokenIsRejected() throws Exception {
        Resp r = get("/internal/reconcile/portfolios", Map.of());
        assertThat(r.status).isIn(401, 403);
        Map<String, Object> b = r.map();
        assertThat(b.get("code")).isIn("UNAUTHORIZED", "FORBIDDEN");
    }

    @Test
    void quotesAndReconcile() throws Exception {
        Resp mm = postJson("/admin/players", Map.of("displayName", "MM", "kind", "BOT"),
                Map.of("X-Admin-Token", "test-admin-token-test-token-1234567890"));
        assertThat(mm.status).isEqualTo(201);
        String mmId = (String) mm.map().get("playerId");
        String mmKey = (String) mm.map().get("apiKey");

        Resp inst = postJson("/admin/instruments", Map.of(
                "ticker", "ABC",
                "memeId", UUID.randomUUID().toString(),
                "initialPriceMinor", 100,
                "totalShares", 100,
                "marketMakerPlayerId", mmId), Map.of("X-Admin-Token", "test-admin-token-test-token-1234567890"));
        assertThat(inst.status).isEqualTo(201);

        Resp quotes = get("/api/quotes", apiHeaders(mmKey));
        System.out.println("QUOTES_DEBUG status=" + quotes.status + " body=" + quotes.body);
        assertThat(quotes.status).isEqualTo(200);
        List<Object> qs = quotes.list();
        assertThat(qs).isNotEmpty();
        assertThat(((Map<?, ?>) qs.get(0)).get("ticker")).isEqualTo("ABC");

        Resp rec = get("/internal/reconcile/portfolios", Map.of("X-Internal-Token", "test-internal-token-test-token-123456789"));
        assertThat(rec.status).isEqualTo(200);
        List<Map<String, Object>> reconcileEntries = rec.list().stream()
                .map(o -> (Map<String, Object>) o)
                .toList();
        Map<String, Object> mmEntry = reconcileEntries.stream()
                .filter(e -> mmId.equals(e.get("playerId")))
                .findFirst()
                .orElseThrow();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mmPositions = (List<Map<String, Object>>) mmEntry.get("positions");
        assertThat(mmPositions).hasSize(1);
        assertThat(mmPositions.get(0)).containsEntry("ticker", "ABC");
        assertThat(((Number) mmPositions.get(0).get("quantity")).longValue()).isEqualTo(100L);
        assertThat(((Number) mmPositions.get(0).get("reservedQuantity")).longValue()).isEqualTo(0L);
        assertThat(((Number) mmPositions.get(0).get("avgPriceMinor")).longValue()).isEqualTo(100L);
        // Old path is not in the contract: must not be routed (404/401).
        Resp oldPath = get("/api/internal/reconcile/portfolios", Map.of("X-Internal-Token", "test-internal-token-test-token-123456789"));
        assertThat(oldPath.status).isIn(401, 404);
        Resp oldPathNoToken = get("/api/internal/reconcile/portfolios", Map.of());
        assertThat(oldPathNoToken.status).isIn(401, 403);
    }

    private Map<String, String> apiHeaders(String apiKey) {
        return Map.of("X-API-Key", apiKey);
    }

    private Resp get(String path, Map<String, String> headers) throws Exception {
        return send("GET", path, null, headers);
    }

    private Resp postJson(String path, Object body, Map<String, String> headers) throws Exception {
        return send("POST", path, body, headers);
    }

    private Resp send(String method, String path, Object body, Map<String, String> headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (body != null) {
            b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            b.header("Content-Type", "application/json");
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (headers != null) headers.forEach(b::header);
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(r.statusCode(), r.body(), r.headers().map());
    }

    record Resp(int status, String body, Map<String, List<String>> headers) {
        @SuppressWarnings("unchecked")
        Map<String, Object> map() throws Exception {
            return new ObjectMapper().readValue(body, new TypeReference<>() {});
        }

        @SuppressWarnings("unchecked")
        List<Object> list() throws Exception {
            return new ObjectMapper().readValue(body, new TypeReference<>() {});
        }
    }
}
