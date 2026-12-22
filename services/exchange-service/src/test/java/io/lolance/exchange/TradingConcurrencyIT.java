package io.lolance.exchange;

import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderType;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.ApiKey;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.ApiKeyRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.ApiKeyAuthenticationFilter;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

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

/**
 * П. 4.3: 100 concurrent orders against a balance that can fund exactly one of
 * them. Exactly one must succeed; every other attempt must fail with
 * INSUFFICIENT_FUNDS and must not leave money or shares reserved.
 */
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
                "exchange.kafka.enabled=false",
                // The limiter is not the subject here: keep it far above the burst.
                "exchange.rate-limit.default-rps=100000",
                "exchange.rate-limit.market-maker-rps=100000",
                "exchange.fees.maker-bps=0",
                "exchange.fees.taker-bps=0",
                "spring.mail.host=localhost",
                "spring.mail.port=1025"
        })
class TradingConcurrencyIT {

    private static final int ATTEMPTS = 100;
    private static final long BUYER_BALANCE_MINOR = 1_000_000L;
    private static final long ORDER_QUANTITY = 10L;
    // quantity * price == the entire balance: only one order can reserve it.
    private static final long ORDER_PRICE_MINOR = BUYER_BALANCE_MINOR / ORDER_QUANTITY;

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @LocalServerPort
    int port;

    @Autowired
    PlayerRepository playerRepository;

    @Autowired
    ApiKeyRepository apiKeyRepository;

    @Autowired
    ExchangeCoreService exchangeCoreService;

    @Autowired
    DSLContext dsl;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void hundredConcurrentOrdersOnOneBalance_yieldExactlyOneReservation() throws Exception {
        UUID mmId = existingMarketMakerId();
        String buyerKey = seedPlayer("4.3 Buyer").apiKey();
        String ticker = "CONC43";
        var instrument = exchangeCoreService.registerInstrument(ticker, UUID.randomUUID(), 100L, 1000L, mmId);
        assertThat(instrument.ticker()).isEqualTo(ticker);

        Map<String, Object> body = Map.of(
                "ticker", ticker,
                "side", OrderSide.BUY.name(),
                "type", OrderType.LIMIT.name(),
                "quantity", ORDER_QUANTITY,
                "priceMinor", ORDER_PRICE_MINOR);

        ExecutorService executor = Executors.newFixedThreadPool(ATTEMPTS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Resp>> futures = new ArrayList<>();
        for (int i = 0; i < ATTEMPTS; i++) {
            String idem = "conc43-" + i;
            futures.add(executor.submit(() -> {
                start.await();
                return postJson("/api/orders", body, Map.of("X-API-Key", buyerKey, "Idempotency-Key", idem));
            }));
        }
        start.countDown();

        int succeeded = 0;
        List<Resp> failures = new ArrayList<>();
        for (Future<Resp> future : futures) {
            Resp resp = future.get();
            if (resp.status == 200 || resp.status == 201) {
                succeeded++;
            } else {
                failures.add(resp);
            }
        }
        executor.shutdown();

        assertThat(succeeded).isEqualTo(1);
        assertThat(failures).hasSize(ATTEMPTS - 1);
        for (Resp failure : failures) {
            assertThat(failure.status).isIn(409, 422);
            Map<String, Object> problem = failure.map();
            assertThat(problem.get("code")).isEqualTo("INSUFFICIENT_FUNDS");
            // No 5xx, no silent success, no leaked reservation.
            assertThat(failure.status).isLessThan(500);
        }

        Map<String, Object> portfolio = getPortfolio(buyerKey);
        assertThat(((Number) portfolio.get("balanceMinor")).longValue()).isEqualTo(BUYER_BALANCE_MINOR);
        assertThat(((Number) portfolio.get("reservedMinor")).longValue()).isEqualTo(BUYER_BALANCE_MINOR);
        assertThat(((Number) portfolio.get("balanceMinor")).longValue()
                - ((Number) portfolio.get("reservedMinor")).longValue()).isZero();

        Resp orders = get("/api/orders?ticker=" + ticker, Map.of("X-API-Key", buyerKey));
        assertThat(orders.status).isEqualTo(200);
        assertThat(orders.list()).hasSize(1);
    }

    private SeededPlayer seedPlayer(String name) {
        Instant now = Instant.now();
        UUID playerId = UUID.randomUUID();
        String rawKey = "seed-key-" + UUID.randomUUID();
        playerRepository.insert(new Player(playerId, name, PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null, now, now));
        exchangeCoreService.createAccount(playerId, BUYER_BALANCE_MINOR);
        apiKeyRepository.insert(new ApiKey(ApiKeyAuthenticationFilter.sha256Hex(rawKey),
                rawKey.substring(0, 12), playerId, "4.3-seed", now, null, null, false));
        return new SeededPlayer(playerId, rawKey);
    }

    /** idx_players_singleton_kind allows exactly one MARKET_MAKER: reuse the bootstrap one. */
    private UUID existingMarketMakerId() {
        UUID id = dsl.fetchOne("select id from players where kind = 'MARKET_MAKER' limit 1")
                .getValue(0, UUID.class);
        assertThat(id).isNotNull();
        return id;
    }

    private record SeededPlayer(UUID playerId, String apiKey) {
    }

    private Map<String, Object> getPortfolio(String apiKey) throws Exception {
        Resp resp = get("/api/portfolio", Map.of("X-API-Key", apiKey));
        assertThat(resp.status).isEqualTo(200);
        return resp.map();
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
            return new ObjectMapper().readValue(body, new TypeReference<>() {
            });
        }

        List<Object> list() throws Exception {
            return new ObjectMapper().readValue(body, new TypeReference<>() {
            });
        }
    }
}
