package io.lolance.exchange;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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
                "exchange.rate-limit.default-rps=100000",
                "exchange.rate-limit.market-maker-rps=100000",
                "spring.mail.host=localhost",
                "spring.mail.port=1025",
                "exchange.auth.code-secret=test-code-secret-test-code-secret-32"
        })
class ExchangeInstrumentsPaginationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void instrumentsPageReturnsRequestedSliceAndTotals() throws Exception {
        Map<String, Object> mm = createPlayer("MM Bot", "BOT");
        Map<String, Object> buyer = createPlayer("Buyer", "HUMAN");
        String mmId = (String) mm.get("playerId");
        String buyerKey = (String) buyer.get("apiKey");

        register("AAA", mmId);
        register("BBB", mmId);
        register("PEPE", mmId);

        Resp page0 = get("/api/instruments/page?page=0&size=2", apiHeaders(buyerKey));
        assertThat(page0.status).isEqualTo(200);
        Map<String, Object> page0Map = page0.map();
        List<Object> items = (List<Object>) page0Map.get("items");
        assertThat(items).hasSize(2);
        assertThat(((Map<String, Object>) items.get(0)).get("ticker")).isEqualTo("AAA");
        assertThat(((Map<String, Object>) items.get(1)).get("ticker")).isEqualTo("BBB");
        assertThat(((Number) page0Map.get("page")).intValue()).isZero();
        assertThat(((Number) page0Map.get("size")).intValue()).isEqualTo(2);
        assertThat(((Number) page0Map.get("totalElements")).longValue()).isEqualTo(3);
        assertThat(((Number) page0Map.get("totalPages")).intValue()).isEqualTo(2);

        Resp page1 = get("/api/instruments/page?page=1&size=2", apiHeaders(buyerKey));
        List<Object> page1Items = (List<Object>) page1.map().get("items");
        assertThat(page1Items).hasSize(1);
        assertThat(((Map<String, Object>) page1Items.getFirst()).get("ticker")).isEqualTo("PEPE");

        Resp pageAll = get("/api/instruments/page?page=0&size=100", apiHeaders(buyerKey));
        assertThat(((List<Object>) pageAll.map().get("items"))).hasSize(3);

        Resp pageEmpty = get("/api/instruments/page?page=5&size=2", apiHeaders(buyerKey));
        assertThat(((List<Object>) pageEmpty.map().get("items"))).isEmpty();
        assertThat(((Number) pageEmpty.map().get("totalElements")).longValue()).isEqualTo(3);
        assertThat(((Number) pageEmpty.map().get("totalPages")).intValue()).isEqualTo(2);

        Resp all = get("/api/instruments", apiHeaders(buyerKey));
        assertThat(all.status).isEqualTo(200);
        assertThat(all.list()).hasSize(3);
    }

    private Map<String, Object> createPlayer(String name, String kind) throws Exception {
        Resp resp = postJson("/admin/players", Map.of("displayName", name, "kind", kind), adminHeaders());
        assertThat(resp.status).isEqualTo(201);
        return resp.map();
    }

    private void register(String ticker, String mmId) throws Exception {
        Resp resp = postJson("/admin/instruments", Map.of(
                "ticker", ticker,
                "memeId", UUID.randomUUID().toString(),
                "initialPriceMinor", 100,
                "totalShares", 1000,
                "marketMakerPlayerId", mmId
        ), adminHeaders());
        assertThat(resp.status).isEqualTo(201);
    }

    private Map<String, String> adminHeaders() {
        return Map.of("X-Admin-Token", "test-admin-token-test-token-1234567890");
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
        headers.forEach(b::header);
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(r.statusCode(), r.body(), r.headers().map());
    }

    record Resp(int status, String body, Map<String, List<String>> headers) {
        Map<String, Object> map() throws Exception {
            return new ObjectMapper().readValue(body, new TypeReference<>() {});
        }

        List<Object> list() throws Exception {
            return new ObjectMapper().readValue(body, new TypeReference<>() {});
        }
    }
}