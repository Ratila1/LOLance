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
                "exchange.auth.code-secret=test-code-secret-test-code-secret-32",
                "exchange.security.jwt.secret=test-secret-test-secret-test-secret-32",
                "exchange.security.jwt.issuer=test-issuer",
                "exchange.security.jwt.ttl-seconds=3600",
                "exchange.security.api-key-env=test",
                "exchange.mail.base-url=http://localhost:8081",
                "exchange.bootstrap.initial-balance-minor=1000000",
                "exchange.rate-limit.default-rps=100000",
                "exchange.rate-limit.market-maker-rps=100000",
                "exchange.market.min-last-price-qty=1",
                "spring.mail.host=localhost",
                "spring.mail.port=1025"
        })
class ExchangeIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void endToEnd_tradingAuthPortfolioAndIdempotency() throws Exception {
        // register
        Resp reg = postJson("/api/auth/register", Map.of(
                "email", "user@example.com",
                "password", "password123",
                "displayName", "User One"
        ), Map.of());
        assertThat(reg.status).isEqualTo(200);

        // login before verification fails with unified 401 (no EMAIL_NOT_CONFIRMED oracle)
        Resp loginBad = postJson("/api/auth/login", Map.of(
                "email", "user@example.com",
                "password", "password123"
        ), Map.of());
        assertThat(loginBad.status).isEqualTo(401);

        // admin auth required
        Resp noAdmin = postJson("/admin/players", Map.of("displayName", "X", "kind", "BOT"), Map.of());
        assertThat(noAdmin.status).isBetween(401, 403);

        Map<String, Object> mm = createPlayer("MM Bot", "BOT");
        Map<String, Object> buyer = createPlayer("Buyer", "HUMAN");
        String mmKey = (String) mm.get("apiKey");
        String buyerKey = (String) buyer.get("apiKey");
        UUID mmId = UUID.fromString((String) mm.get("playerId"));

        // instrument
        Resp inst = postJson("/admin/instruments", Map.of(
                "ticker", "PEPE",
                "memeId", UUID.randomUUID().toString(),
                "initialPriceMinor", 100,
                "totalShares", 1000,
                "marketMakerPlayerId", mmId.toString()
        ), Map.of("X-Admin-Token", "test-admin-token-test-token-1234567890"));
        assertThat(inst.status).isEqualTo(201);
        assertThat(inst.map().get("ticker")).isEqualTo("PEPE");

        // list/get instrument
        Resp instruments = get("/api/instruments", apiHeaders(buyerKey));
        assertThat(instruments.status).isEqualTo(200);
        assertThat(instruments.list()).hasSize(1);
        Resp one = get("/api/instruments/PEPE", apiHeaders(buyerKey));
        assertThat(one.status).isEqualTo(200);

        // MM places sell limit
        Resp sell = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "SELL", "type", "LIMIT", "quantity", 10, "priceMinor", 150),
                apiHeaders(mmKey, "sell-1"));
        assertThat(sell.status).isEqualTo(201);
        assertThat(sell.map().get("status")).isEqualTo("OPEN");

        // buyer limit crosses at resting price
        Resp buy = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "BUY", "type", "LIMIT", "quantity", 4, "priceMinor", 200),
                apiHeaders(buyerKey, "buy-1"));
        assertThat(buy.status).isEqualTo(201);
        assertThat(buy.map().get("status")).isEqualTo("FILLED");
        assertThat(((Number) buy.map().get("filledQuantity")).longValue()).isEqualTo(4);

        // idempotent replay
        Resp replay = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "BUY", "type", "LIMIT", "quantity", 4, "priceMinor", 200),
                apiHeaders(buyerKey, "buy-1"));
        assertThat(replay.status).isEqualTo(200);
        assertThat(replay.header("Idempotent-Replayed")).isEqualTo("true");
        assertThat(replay.map().get("orderId")).isEqualTo(buy.map().get("orderId"));

        // idempotency conflict
        Resp conflict = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "BUY", "type", "LIMIT", "quantity", 5, "priceMinor", 200),
                apiHeaders(buyerKey, "buy-1"));
        assertThat(conflict.status).isEqualTo(422);
        assertThat(conflict.map().get("code")).isEqualTo("IDEMPOTENCY_KEY_REUSED");

        // portfolios (4 * 150 = 600; taker fee = 1, maker fee = 1)
        Map<String, Object> buyerPortfolio = getPortfolio(buyerKey);
        assertThat(((Number) buyerPortfolio.get("balanceMinor")).longValue()).isEqualTo(999399L);
        assertThat(((Number) buyerPortfolio.get("reservedMinor")).longValue()).isEqualTo(0L);
        List<Map<String, Object>> buyerPos = (List<Map<String, Object>>) buyerPortfolio.get("positions");
        assertThat(buyerPos).hasSize(1);
        assertThat(((Number) buyerPos.get(0).get("quantity")).longValue()).isEqualTo(4L);
        assertThat(((Number) buyerPos.get(0).get("avgPriceMinor")).longValue()).isEqualTo(150L);

        Map<String, Object> mmPortfolio = getPortfolio(mmKey);
        assertThat(((Number) mmPortfolio.get("balanceMinor")).longValue()).isEqualTo(1000599L);
        List<Map<String, Object>> mmPos = (List<Map<String, Object>>) mmPortfolio.get("positions");
        assertThat(((Number) mmPos.get(0).get("quantity")).longValue()).isEqualTo(996L);
        assertThat(((Number) mmPos.get(0).get("reservedQuantity")).longValue()).isEqualTo(6L);

        // orderbook and trades
        Resp ob = get("/api/orderbook/PEPE?depth=10", apiHeaders(buyerKey));
        assertThat(ob.status).isEqualTo(200);
        assertThat(((Number) ob.map().get("lastPriceMinor")).longValue()).isEqualTo(150L);
        List<Map<String, Object>> asks = (List<Map<String, Object>>) ob.map().get("asks");
        assertThat(((Number) asks.get(0).get("priceMinor")).longValue()).isEqualTo(150L);
        assertThat(((Number) asks.get(0).get("quantity")).longValue()).isEqualTo(6L);

        Resp trades = get("/api/trades?ticker=PEPE", apiHeaders(buyerKey));
        assertThat(trades.status).isEqualTo(200);
        assertThat(trades.list()).hasSize(1);

        // cancel remaining sell order
        String sellId = (String) sell.map().get("orderId");
        Resp cancelled = delete("/api/orders/" + sellId, apiHeaders(mmKey));
        assertThat(cancelled.status).isEqualTo(200);
        assertThat(cancelled.map().get("status")).isEqualTo("CANCELLED");
        Map<String, Object> mmAfterCancel = getPortfolio(mmKey);
        List<Map<String, Object>> mmPos2 = (List<Map<String, Object>>) mmAfterCancel.get("positions");
        assertThat(((Number) mmPos2.get(0).get("reservedQuantity")).longValue()).isEqualTo(0L);

        // insufficient funds (quantity within validation limit but cost exceeds balance)
        Resp tooBig = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "BUY", "type", "LIMIT", "quantity", 10000, "priceMinor", 1000),
                apiHeaders(buyerKey, "too-big"));
        assertThat(tooBig.status).isEqualTo(422);
        assertThat(tooBig.map().get("code")).isEqualTo("INSUFFICIENT_FUNDS");

        // insufficient shares (buyer owns 4)
        Resp noShares = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "SELL", "type", "LIMIT", "quantity", 100, "priceMinor", 100),
                apiHeaders(buyerKey, "no-shares"));
        assertThat(noShares.status).isEqualTo(422);
        assertThat(noShares.map().get("code")).isEqualTo("INSUFFICIENT_SHARES");

        // market order no liquidity -> rejected
        Resp marketBuy = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "BUY", "type", "MARKET", "quantity", 1),
                apiHeaders(buyerKey, "mkt-1"));
        assertThat(marketBuy.status).isEqualTo(201);
        assertThat(marketBuy.map().get("status")).isEqualTo("REJECTED");

        // self-trade prevention
        Resp selfSell = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "SELL", "type", "LIMIT", "quantity", 1, "priceMinor", 100),
                apiHeaders(mmKey, "self-sell"));
        assertThat(selfSell.status).isEqualTo(201);
        Resp selfBuy = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "BUY", "type", "LIMIT", "quantity", 1, "priceMinor", 100),
                apiHeaders(mmKey, "self-buy"));
        assertThat(selfBuy.status).isEqualTo(201);
        assertThat(selfBuy.map().get("status")).isEqualTo("OPEN");
        Map<String, Object> mmAfterSelf = getPortfolio(mmKey);
        // 1 * 100 notional + ceil(100 * 10 / 10_000) fee reserve = 101
        assertThat(((Number) mmAfterSelf.get("reservedMinor")).longValue()).isEqualTo(101L);

        // get order / list orders / my trades
        Resp got = get("/api/orders/" + selfBuy.map().get("orderId"), apiHeaders(mmKey));
        assertThat(got.status).isEqualTo(200);
        Resp list = get("/api/orders?status=OPEN&ticker=PEPE", apiHeaders(mmKey));
        assertThat(list.status).isEqualTo(200);
        assertThat(list.list()).isNotEmpty();
        Resp myTrades = get("/api/trades?mine=true", apiHeaders(buyerKey));
        assertThat(myTrades.status).isEqualTo(200);
        assertThat(myTrades.list()).hasSize(1);

        // unknown ticker / validation
        Resp badTicker = postJson("/api/orders", Map.of("ticker", "NOPE", "side", "BUY", "type", "LIMIT", "quantity", 1, "priceMinor", 100),
                apiHeaders(buyerKey, "bad-ticker"));
        assertThat(badTicker.status).isEqualTo(404);
        Resp badReq = postJson("/api/orders", Map.of("ticker", "PEPE", "side", "BUY", "type", "LIMIT", "quantity", 1),
                apiHeaders(buyerKey, "bad-req"));
        assertThat(badReq.status).isEqualTo(400);

        // api key auth works for /api/me
        Resp me = get("/api/me", apiHeaders(buyerKey));
        assertThat(me.status).isEqualTo(200);
        assertThat(me.map().get("email")).isNull();
    }

    private Map<String, Object> createPlayer(String name, String kind) throws Exception {
        Resp resp = postJson("/admin/players", Map.of("displayName", name, "kind", kind), Map.of("X-Admin-Token", "test-admin-token-test-token-1234567890"));
        assertThat(resp.status).isEqualTo(201);
        return resp.map();
    }

    private Map<String, Object> getPortfolio(String apiKey) throws Exception {
        Resp resp = get("/api/portfolio", apiHeaders(apiKey));
        assertThat(resp.status).isEqualTo(200);
        return resp.map();
    }

    private Map<String, String> adminHeaders() { return Map.of("X-Admin-Token", "test-admin-token-test-token-1234567890"); }
    private Map<String, String> apiHeaders(String apiKey) { return Map.of("X-API-Key", apiKey); }
    private Map<String, String> apiHeaders(String apiKey, String idem) { return Map.of("X-API-Key", apiKey, "Idempotency-Key", idem); }

    private Resp get(String path, Map<String, String> headers) throws Exception { return send("GET", path, null, headers); }
    private Resp delete(String path, Map<String, String> headers) throws Exception { return send("DELETE", path, null, headers); }
    private Resp postJson(String path, Object body, Map<String, String> headers) throws Exception { return send("POST", path, body, headers); }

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
        Map<String, Object> map() throws Exception { return new ObjectMapper().readValue(body, new TypeReference<>() {}); }
        List<Object> list() throws Exception { return new ObjectMapper().readValue(body, new TypeReference<>() {}); }
        String header(String name) { return headers.entrySet().stream().filter(e -> e.getKey() != null && e.getKey().equalsIgnoreCase(name)).flatMap(e -> e.getValue().stream()).findFirst().orElse(null); }
    }
}
