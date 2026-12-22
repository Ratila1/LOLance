package io.lolance.exchange;

import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderType;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.ApiKey;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.ApiKeyRepository;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.ApiKeyAuthenticationFilter;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * в•ЁРЇ. 4.1: Kafka unavailable for a while. Orders keep being accepted, the outbox
 * grows (pending and lag), and once Kafka returns every event is delivered С‚РђР¤
 * no gaps, and the outbox holds exactly one row per eventId.
 *
 * Kafka is paused (SIGSTOP) instead of stopped so the broker keeps its port
 * bindings and data directory: the restart scenario itself is covered by the
 * scripts/chaos/restart-mid-trading.sh script.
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
                "exchange.rate-limit.default-rps=100000",
                "exchange.rate-limit.market-maker-rps=100000",
                "exchange.outbox.publisher.send-timeout-seconds=1",
                "exchange.outbox.publisher.poll-interval-ms=200",
                "exchange.outbox.publisher.batch-size=10",
                "exchange.outbox.publisher.max-attempts=50",
                "spring.mail.host=localhost",
                "spring.mail.port=1025"
        })
class OutboxKafkaOutageIT {

    private static final int ORDERS_BEFORE_OUTAGE = 5;
    private static final int ORDERS_DURING_OUTAGE = 5;

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.9.1"));

    @LocalServerPort
    int port;

    @Autowired
    PlayerRepository playerRepository;

    @Autowired
    ApiKeyRepository apiKeyRepository;

    @Autowired
    ExchangeCoreService exchangeCoreService;

    @Autowired
    OutboxRepository outboxRepository;

    @Autowired
    DSLContext dsl;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void ordersAcceptedDuringOutageAreAllDeliveredAfterKafkaReturns() throws Exception {
        UUID mmId = existingMarketMakerId();
        String apiKey = seedPlayer("4.1 Buyer");
        String ticker = "OUTAGE41";
        exchangeCoreService.registerInstrument(ticker, UUID.randomUUID(), 100L, 1000L, mmId);

        placeRestingOrders(apiKey, ticker, ORDERS_BEFORE_OUTAGE, "before");

        await().atMost(Duration.ofMinutes(2))
                .pollInterval(Duration.ofMillis(500))
                .until(() -> outboxRepository.countPending() == 0);
        assertThat(outboxRepository.countPending()).isZero();

        pauseKafka();
        try {
            placeRestingOrders(apiKey, ticker, ORDERS_DURING_OUTAGE, "during");

            // Orders are accepted while Kafka is down; the outbox absorbs the backlog.
            await().atMost(Duration.ofSeconds(60))
                    .pollInterval(Duration.ofMillis(500))
                    .until(() -> outboxRepository.countPending() >= ORDERS_DURING_OUTAGE);
            assertThat(outboxRepository.stats().oldestCreatedAt()).isNotNull();
        } finally {
            unpauseKafka();
        }

        await().atMost(Duration.ofMinutes(3))
                .pollInterval(Duration.ofSeconds(1))
                .until(() -> outboxRepository.countPending() == 0);

        List<UUID> orderOutboxIds = dsl.fetch("""
                select id from outbox
                where topic = 'orders' and event_type = 'OrderPlaced' and key = ?
                order by created_at
                """, ticker).getValues(0, UUID.class);
        assertThat(orderOutboxIds).hasSize(ORDERS_BEFORE_OUTAGE + ORDERS_DURING_OUTAGE);
        assertThat(outboxRepository.countDead()).isZero();

        Map<UUID, String> expectedTrace = new HashMap<>();
        var orderRows = dsl.fetch("""
                select id, created_at, event_type, key, trace_context
                from outbox
                where topic = 'orders' and event_type = 'OrderPlaced' and key = ?
                order by created_at
                """, ticker);
        for (var row : orderRows) {
            UUID id = row.get("id", UUID.class);
            String traceContext = row.get("trace_context", String.class);
            assertThat(traceContext).as("trace_context for %s (%s/%s)", id,
                    row.get("event_type", String.class), row.get("key", String.class))
            .matches("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");
            expectedTrace.put(id, traceContext);
        }

        Map<UUID, String> deliveredTraceparents = consumeOrderEvents(orderOutboxIds.size());
        assertThat(deliveredTraceparents.keySet()).containsAll(orderOutboxIds);
        for (var entry : deliveredTraceparents.entrySet()) {
            assertThat(entry.getValue()).as("traceparent header for %s", entry.getKey())
                    .isEqualTo(expectedTrace.get(entry.getKey()));
        }
        assertThat(outboxRepository.countPending()).isZero();
    }

    private void placeRestingOrders(String apiKey, String ticker, int count, String phase) throws Exception {
        for (int i = 0; i < count; i++) {
            Map<String, Object> body = Map.of(
                    "ticker", ticker,
                    "side", OrderSide.BUY.name(),
                    "type", OrderType.LIMIT.name(),
                    "quantity", 1,
                    "priceMinor", 100);
            Resp resp = post("/api/orders", body, Map.of(
                    "X-API-Key", apiKey,
                    "Idempotency-Key", "outage-" + phase + "-" + i));
            assertThat(resp.status).as("order %s #%d body=%s", phase, i, resp.body).isIn(200, 201);
        }
    }

    private void pauseKafka() {
        kafka.getDockerClient().pauseContainerCmd(kafka.getContainerId()).exec();
    }

    private void unpauseKafka() {
        kafka.getDockerClient().unpauseContainerCmd(kafka.getContainerId()).exec();
    }

    /** Reads the orders topic until every expected eventId has been seen. */
    private Map<UUID, String> consumeOrderEvents(int expected) {
        Map<String, Object> props = Map.of(
                "bootstrap.servers", kafka.getBootstrapServers(),
                "group.id", "outage-verify-" + UUID.randomUUID(),
                "auto.offset.reset", "earliest",
                "enable.auto.commit", "false",
                "key.deserializer", StringDeserializer.class,
                "value.deserializer", StringDeserializer.class);
        Map<UUID, String> traceparents = new HashMap<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of("orders"));
            long deadline = System.currentTimeMillis() + Duration.ofSeconds(60).toMillis();
            while (traceparents.size() < expected && System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
                for (ConsumerRecord<String, String> record : records) {
                    var header = record.headers().lastHeader("event-id");
                    if (header != null) {
                        UUID id = UUID.fromString(new String(header.value(), StandardCharsets.UTF_8));
                        traceparents.put(id, headerValue(record, "traceparent"));
                    }
                }
            }
        }
        return traceparents;
    }

    private static String headerValue(ConsumerRecord<?, ?> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private String seedPlayer(String name) {
        Instant now = Instant.now();
        UUID playerId = UUID.randomUUID();
        String rawKey = "seed-key-" + UUID.randomUUID();
        playerRepository.insert(new Player(playerId, name, PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null, now, now));
        exchangeCoreService.createAccount(playerId, 1_000_000L);
        apiKeyRepository.insert(new ApiKey(ApiKeyAuthenticationFilter.sha256Hex(rawKey),
                rawKey.substring(0, 12), playerId, "4.1-seed", now, null, null, false));
        return rawKey;
    }

    /** idx_players_singleton_kind allows exactly one MARKET_MAKER: reuse the bootstrap one. */
    private UUID existingMarketMakerId() {
        UUID id = dsl.fetchOne("select id from players where kind = 'MARKET_MAKER' limit 1")
                .getValue(0, UUID.class);
        assertThat(id).isNotNull();
        return id;
    }

    private Resp post(String path, Object body, Map<String, String> headers) throws Exception {
        var mapper = new tools.jackson.databind.ObjectMapper();
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        headers.forEach(b::header);
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(r.statusCode(), r.body());
    }

    record Resp(int status, String body) {
    }
}

