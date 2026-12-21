package io.lolance.exchange;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.application.core.MemeEventService;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.ApiKey;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.messaging.MemeDelistedEvent;
import io.lolance.exchange.infrastructure.persistence.ApiKeyRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.ApiKeyAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
class Phase1MoneyTest {

    private static final String ADMIN = "test-admin-token-test-token-1234567890";

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @LocalServerPort
    int port;

    @Autowired
    MemeEventService memeEventService;

    @Autowired
    PlayerRepository playerRepository;

    @Autowired
    ApiKeyRepository apiKeyRepository;

    @Autowired
    ExchangeCoreService exchangeCoreService;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void delist_settlesPositionsCreditsSellersAndCancelsOpenOrders() throws Exception {
        Map<String, Object> mm = createPlayer("P1 MM", "BOT");
        Map<String, Object> buyer = createPlayer("P1 Buyer", "HUMAN");
        String mmKey = (String) mm.get("apiKey");
        String buyerKey = (String) buyer.get("apiKey");
        UUID mmId = UUID.fromString((String) mm.get("playerId"));
        UUID memeId = UUID.randomUUID();

        Resp inst = postJson("/admin/instruments", Map.of(
                "ticker", "P1DELIST",
                "memeId", memeId.toString(),
                "initialPriceMinor", 100,
                "totalShares", 1000,
                "marketMakerPlayerId", mmId.toString()
        ), Map.of("X-Admin-Token", ADMIN));
        assertThat(inst.status).isEqualTo(201);

        // MM sells 10 @100; buyer buys 4 (filled @100, lastPrice=100).
        Resp sell = postJson("/api/orders", Map.of("ticker", "P1DELIST", "side", "SELL", "type", "LIMIT", "quantity", 10, "priceMinor", 100),
                apiHeaders(mmKey, "p1-mm-sell"));
        assertThat(sell.status).isEqualTo(201);
        Resp buy = postJson("/api/orders", Map.of("ticker", "P1DELIST", "side", "BUY", "type", "LIMIT", "quantity", 4, "priceMinor", 200),
                apiHeaders(buyerKey, "p1-buy"));
        assertThat(buy.status).isEqualTo(201);
        assertThat(buy.map().get("status")).isEqualTo("FILLED");

        // Buyer leaves 3 reserved on an open sell; delist must cancel it and settle all 4.
        Resp openSell = postJson("/api/orders", Map.of("ticker", "P1DELIST", "side", "SELL", "type", "LIMIT", "quantity", 3, "priceMinor", 250),
                apiHeaders(buyerKey, "p1-buyer-open-sell"));
        assertThat(openSell.status).isEqualTo(201);
        assertThat(openSell.map().get("status")).isEqualTo("OPEN");

        Map<String, Object> before = getPortfolio(buyerKey);
        long balanceBefore = ((Number) before.get("balanceMinor")).longValue();
        // 1_000_000 - (4*100) - ceil(400 * 10 / 10_000) = 999_599
        assertThat(balanceBefore).isEqualTo(999_599L);

        // On the old code this throws: settlePosition debited the SYSTEM account below 0,
        // violating chk_accounts_balance_non_negative, rolling back the whole delist.
        memeEventService.handleMemeDelisted(new MemeDelistedEvent(
                UUID.randomUUID(), Instant.now().toString(), 1, memeId, "P1DELIST", "test-delist", null));

        Resp instrument = get("/api/instruments/P1DELIST", apiHeaders(buyerKey));
        assertThat(instrument.status).isEqualTo(200);
        assertThat(instrument.map().get("status")).isEqualTo("DELISTED");

        Resp cancelledOrder = get("/api/orders/" + openSell.map().get("orderId"), apiHeaders(buyerKey));
        assertThat(cancelledOrder.status).isEqualTo(200);
        assertThat(cancelledOrder.map().get("status")).isEqualTo("CANCELLED");

        Resp mmSellOrder = get("/api/orders/" + sell.map().get("orderId"), apiHeaders(mmKey));
        assertThat(mmSellOrder.map().get("status")).isEqualTo("CANCELLED");

        // Buyer: 4 shares settled at lastPrice 100 -> +400, position fully closed.
        Map<String, Object> after = getPortfolio(buyerKey);
        assertThat(((Number) after.get("balanceMinor")).longValue()).isEqualTo(balanceBefore + 4L * 100L);
        assertThat(((Number) after.get("reservedMinor")).longValue()).isEqualTo(0L);
        Map<String, Object> buyerPos = positionFor(after, "P1DELIST");
        assertThat(((Number) buyerPos.get("quantity")).longValue()).isEqualTo(0L);
        assertThat(((Number) buyerPos.get("reservedQuantity")).longValue()).isEqualTo(0L);

        // MM: 1_000_000 + (400 - 1 maker fee) + 996*100 settled at 100 = 1_099_999.
        Map<String, Object> mmAfter = getPortfolio(mmKey);
        assertThat(((Number) mmAfter.get("balanceMinor")).longValue()).isEqualTo(1_099_999L);
        Map<String, Object> mmPos = positionFor(mmAfter, "P1DELIST");
        assertThat(((Number) mmPos.get("quantity")).longValue()).isEqualTo(0L);
        assertThat(((Number) mmPos.get("reservedQuantity")).longValue()).isEqualTo(0L);
    }

    @Test
    void concurrentSameIdempotencyKey_executesOnceAndReplaysSameOrder() throws Exception {
        Map<String, Object> mm = createPlayer("P1 Conc MM", "BOT");
        Map<String, Object> buyer = createPlayer("P1 Conc Buyer", "HUMAN");
        String mmKey = (String) mm.get("apiKey");
        String buyerKey = (String) buyer.get("apiKey");
        UUID mmId = UUID.fromString((String) mm.get("playerId"));

        Resp inst = postJson("/admin/instruments", Map.of(
                "ticker", "CONC1",
                "memeId", UUID.randomUUID().toString(),
                "initialPriceMinor", 100,
                "totalShares", 1000,
                "marketMakerPlayerId", mmId.toString()
        ), Map.of("X-Admin-Token", ADMIN));
        assertThat(inst.status).isEqualTo(201);

        Resp sell = postJson("/api/orders", Map.of("ticker", "CONC1", "side", "SELL", "type", "LIMIT", "quantity", 10, "priceMinor", 100),
                apiHeaders(mmKey, "conc-mm-sell"));
        assertThat(sell.status).isEqualTo(201);

        Map<String, Object> body = Map.of("ticker", "CONC1", "side", "BUY", "type", "LIMIT", "quantity", 4, "priceMinor", 200);
        ExecutorService exec = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Resp>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            futures.add(exec.submit(() -> {
                start.await();
                return postJson("/api/orders", body, apiHeaders(buyerKey, "conc-buy-1"));
            }));
        }
        start.countDown();
        Resp r1 = futures.get(0).get();
        Resp r2 = futures.get(1).get();
        exec.shutdown();

        assertThat(r1.status).isIn(200, 201);
        assertThat(r2.status).isIn(200, 201);
        assertThat(r1.map().get("orderId")).isEqualTo(r2.map().get("orderId"));
        // Exactly one of the two is a replay.
        long replays = List.of(r1, r2).stream().filter(r -> "true".equals(r.header("Idempotent-Replayed"))).count();
        assertThat(replays).isEqualTo(1L);

        Resp orders = get("/api/orders?ticker=CONC1", apiHeaders(buyerKey));
        assertThat(orders.status).isEqualTo(200);
        assertThat(orders.list()).hasSize(1);

        Map<String, Object> portfolio = getPortfolio(buyerKey);
        assertThat(((Number) portfolio.get("balanceMinor")).longValue()).isEqualTo(999_599L);
        assertThat(((Number) portfolio.get("reservedMinor")).longValue()).isEqualTo(0L);
        Map<String, Object> pos = positionFor(portfolio, "CONC1");
        assertThat(((Number) pos.get("quantity")).longValue()).isEqualTo(4L);
        assertThat(((Number) pos.get("reservedQuantity")).longValue()).isEqualTo(0L);
    }

    private Map<String, Object> positionFor(Map<String, Object> portfolio, String ticker) {
        List<Map<String, Object>> positions = (List<Map<String, Object>>) portfolio.get("positions");
        return positions.stream().filter(p -> ticker.equals(p.get("ticker"))).findFirst().orElseThrow();
    }

    // Seed players directly (bypasses POST /admin/players, owned by Phase 2) so this
    // Phase 1 test only exercises trading/delist. Raw key is known and hashed as the
    // ApiKeyAuthenticationFilter expects; expiresAt=null reads as non-expiring.
    private Map<String, Object> createPlayer(String name, String kind) {
        Instant now = Instant.now();
        UUID playerId = UUID.randomUUID();
        String rawKey = "p1-seed-key-" + UUID.randomUUID();
        PlayerKind playerKind = PlayerKind.valueOf(kind);
        playerRepository.insert(new Player(playerId, name, playerKind, PlayerStatus.ACTIVE, null, null, now, now));
        exchangeCoreService.createAccount(playerId, 1_000_000L);
        String hash = ApiKeyAuthenticationFilter.sha256Hex(rawKey);
        apiKeyRepository.insert(new ApiKey(hash, rawKey.substring(0, 12), playerId, "p1-seed", now, null, null, false));
        return Map.of("playerId", playerId.toString(), "apiKey", rawKey);
    }

    private Map<String, Object> getPortfolio(String apiKey) throws Exception {
        Resp resp = get("/api/portfolio", apiHeaders(apiKey));
        assertThat(resp.status).isEqualTo(200);
        return resp.map();
    }

    private Map<String, String> apiHeaders(String apiKey) { return Map.of("X-API-Key", apiKey); }
    private Map<String, String> apiHeaders(String apiKey, String idem) { return Map.of("X-API-Key", apiKey, "Idempotency-Key", idem); }

    private Resp get(String path, Map<String, String> headers) throws Exception { return send("GET", path, null, headers); }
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
