package io.lolance.marketdata;

import io.lolance.marketdata.ingestion.MarketIngestion;
import io.lolance.marketdata.projection.MarketStream;
import io.lolance.marketdata.storage.ClickHouse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.junit.jupiter.Container;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.codec.ServerSentEvent;
import org.reactivestreams.Subscription;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
class MarketIntegrationTest {
    @Container
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.0.0");
    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    @Container
    static GenericContainer<?> ch = new GenericContainer<>("clickhouse/clickhouse-server:24.8")
            .withExposedPorts(8123).withEnv("CLICKHOUSE_USER", "market")
            .withEnv("CLICKHOUSE_PASSWORD", "test").withEnv("CLICKHOUSE_DB", "marketdata")
            .waitingFor(Wait.forHttp("/ping").forPort(8123));

    private final JsonMapper json = new JsonMapper();
    private final HttpClient http = HttpClient.newHttpClient();
    private final UUID player = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private final UUID seller = UUID.randomUUID();
    private String address;

    @Test
    void endToEndAndRecovery() throws Exception {
        createTopics("trades", "memes", "players", "hype");
        var exchange = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        exchange.createContext("/api/internal/reconcile/portfolios", request -> {
            byte[] body = """
                    [{"playerId":"%s","kind":"HUMAN","balanceMinor":995600,"reservedMinor":200}]
                    """.formatted(player).getBytes(UTF_8);
            request.getResponseHeaders().set("Content-Type","application/json");
            request.sendResponseHeaders("internal".equals(request.getRequestHeaders()
                    .getFirst("X-Internal-Token")) ? 200 : 401, body.length);
            request.getResponseBody().write(body);
            request.close();
        });
        exchange.start();
        try (http) {
            var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
            String first = trade(1, 1000, now, "occurredAt");
            String second = trade(2, 1200, now.plusSeconds(1), "occurredAt");
            String hype = """
                    {"eventId":"%s","eventType":"HypeEvent","schemaVersion":1,
                     "memeId":"22222222-2222-2222-2222-222222222222",
                     "ticker":"PIN-ABCDEF","reactionType":"LIKE","count":20,
                     "source":"web-ui","occurredAt":"%s"}
                    """.formatted(UUID.randomUUID(), now);
            send("trades", "PIN-ABCDEF", "TradeExecuted", "not-json");
            send("memes", "PIN-ABCDEF", "MemeListed", """
                    {"eventId":"11111111-1111-1111-1111-111111111111","occurredAt":"%s","schemaVersion":1,
                     "memeId":"22222222-2222-2222-2222-222222222222","ticker":"PIN-ABCDEF",
                     "title":"Pin","imageUrl":"https://img.example/pin.png","tags":["meme"],
                     "initialPriceMinor":900,"totalShares":10000}
                    """.formatted(now));
            // A previous deployment already acknowledged the listing in its old consumer group.
            commitLegacyCatalogOffsets();
            send("players", player.toString(), null, """
                    {"eventId":"cccccccc-cccc-cccc-cccc-cccccccccccc","eventType":"PlayerRegistered",
                     "schemaVersion":1,"occurredAt":"2026-12-09T10:01:00Z",
                     "playerId":"66666666-6666-6666-6666-666666666666","displayName":"Alice",
                     "kind":"HUMAN","initialBalanceMinor":1000000}
                    """);
            send("trades", "PIN-ABCDEF", "TradeExecuted", first);
            send("trades", "PIN-ABCDEF", "TradeExecuted", second);
            send("hype", "PIN-ABCDEF", "HypeEvent", hype);
            try (var app = start(exchange.getAddress().getPort())) {
                awaitMarket();
                assertThat(get("/v3/api-docs").statusCode()).isEqualTo(200);
                assertThat(get("/actuator/health/readiness").statusCode()).isEqualTo(200);
                assertThat(app.getBean(MeterRegistry.class).get("market.data.dlt")
                        .tag("topic", "trades").counter().count()).isEqualTo(1);
                verifySlowClient(app);
                assertThat(read("/api/hype/PIN-ABCDEF").get("totals").get("likes").asLong()).isEqualTo(20);
                assertThat(read("/api/hype?tickers=PIN-ABCDEF,XYZ").get("items").size()).isEqualTo(2);
                assertThat(read("/api/hype/PIN-ABCDEF/series").get("points").size()).isEqualTo(60);
                assertThat(read("/api/analytics/top-movers?by=hype").get("items").get(0)
                        .get("lastPriceMinor").asLong()).isEqualTo(1200);
                var quote = read("/api/quotes").get(0);
                assertThat(quote.get("volume15m").asLong()).isEqualTo(4);
                assertThat(quote.get("change24hPct").asDouble()).isGreaterThan(33);
                var daily = read("/api/analytics/top-movers?window=24h&by=price").get("items").get(0);
                assertThat(daily.get("ticker").asString()).isEqualTo("PIN-ABCDEF");
                assertThat(daily.get("changePct").asDouble()).isEqualTo(quote.get("change24hPct").asDouble());
                assertThat(get("/api/analytics/top-movers?window=24h&by=hype").statusCode()).isEqualTo(400);
                checkCandles();
                assertThat(get("/api/candles/PIN-ABCDEF?interval=bad").statusCode()).isEqualTo(400);
                assertThat(get("/api/hype/bad!").statusCode()).isEqualTo(400);
                assertThat(get("/api/hype/PIN-ABCDEF?window=2s").statusCode()).isEqualTo(400);
                var admin = HttpRequest.newBuilder(URI.create(address + "/admin/leaderboard/reconcile"))
                        .POST(HttpRequest.BodyPublishers.noBody()).timeout(Duration.ofSeconds(10));
                assertThat(http.send(admin.build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
                var result = http.send(admin.header("X-Admin-Token","admin").build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(result.body()).contains("\"positionsCompared\":false", "\"differences\":[]");
                var db = app.getBean(ClickHouse.class);
                assertThat(db.query("SELECT count() AS n FROM trades_raw FINAL").block().get(0).get("n").asInt())
                        .isEqualTo(2);
            }
            // The second delivery is outside the lifetime of the in-process dedup cache.
            send("trades", "PIN-ABCDEF", "TradeExecuted", first);
            send("hype", "PIN-ABCDEF", "HypeEvent", hype);
            try (var app = start(exchange.getAddress().getPort())) {
                await().atMost(Duration.ofSeconds(35)).until(() -> app.getBean(MarketIngestion.class).revision().trades() > 0);
                awaitMarket();
                checkCandles();
                assertThat(read("/api/hype/PIN-ABCDEF").get("totals").get("likes").asLong()).isEqualTo(20);
                send("trades", "PIN-ABCDEF", "TradeExecuted", trade(3, 1200, now.plusSeconds(2), "occurredAt")
                        .replace("MATCH", "DELISTING_SETTLEMENT").replace(player.toString(), "SYS")
                        .replace(seller.toString(), player.toString()).replace("SYS", seller.toString()));
                await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
                        read("/api/leaderboard").get("entries").get(0).get("cashMinor").asLong()).isEqualTo(998000));
                checkCandles();
                verifyLoadAndOutage(app);
            }
        } finally {
            exchange.stop(0);
        }
    }

    private void verifySlowClient(ConfigurableApplicationContext app) {
        var client = new BaseSubscriber<ServerSentEvent<String>>() {
            @Override
            protected void hookOnSubscribe(Subscription subscription) {
                // Simulate a connected browser that consumes nothing.
            }
        };
        var metrics = app.getBean(MeterRegistry.class);
        var redisClient = app.getBean(ReactiveStringRedisTemplate.class);
        var update = json.writeValueAsString(new MarketStream.Update("remote", "PIN-ABCDEF", "price", "{}"));
        app.getBean(MarketStream.class).stream(java.util.Set.of("PIN-ABCDEF")).subscribe(client);
        try {
            Flux.range(0, 400).flatMap(i -> redisClient.convertAndSend("quotes:PIN-ABCDEF", update), 20)
                    .then().block(Duration.ofSeconds(10));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(
                    metrics.get("market.data.sse.dropped").counter().count()).isGreaterThan(0));
        } finally {
            client.cancel();
        }
        assertThat(metrics.get("market.data.sse.open").gauge().value()).isZero();
    }

    private void verifyLoadAndOutage(ConfigurableApplicationContext app) throws Exception {
        var metrics = app.getBean(MeterRegistry.class);
        var cache = app.getBean(ReactiveStringRedisTemplate.class);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(cache.opsForZSet()
                .score("lb:portfolio", player.toString()).block(Duration.ofSeconds(2))).isEqualTo(1000400));
        var inserts = metrics.counter("clickhouse.insert.batches", "table", "trades_raw");
        double before = inserts.count();
        var request = HttpRequest.newBuilder(URI.create(address + "/api/quotes/stream?tickers=PIN-ABCDEF"))
                .timeout(Duration.ofSeconds(30)).GET().build();
        var stream = http.sendAsync(request, HttpResponse.BodyHandlers.ofLines());
        await().until(() -> metrics.get("market.data.sse.open").gauge().value() > 0);
        redis.stop();
        var time = Instant.now();
        try (var producer = new KafkaProducer<String, String>(
                Map.of("bootstrap.servers", kafka.getBootstrapServers(), "linger.ms", 20),
                new StringSerializer(), new StringSerializer())) {
            for (int i = 0; i < 10_000; i++) {
                var record = new ProducerRecord<String, String>("trades", "PIN-ABCDEF",
                        trade(4 + i, 1300, time, "occurredAt"));
                record.headers().add("event-type", "TradeExecuted".getBytes(UTF_8));
                producer.send(record);
            }
            producer.flush();
        }
        try (var lines = stream.get(25, TimeUnit.SECONDS).body()) {
            assertThat(lines.filter(line -> line.startsWith("data:")).findFirst().orElseThrow())
                    .contains("PIN-ABCDEF", "1300");
        }
        await().atMost(Duration.ofSeconds(40)).untilAsserted(() -> assertThat(
                read("/api/quotes").get(0).get("volume15m").asLong()).isEqualTo(20004));
        assertThat(read("/api/leaderboard").get("entries").get(0).get("portfolioValueMinor").asLong())
                .isEqualTo(1000600);
        System.out.println("ClickHouse trade batches for 10000 Kafka records = " + (inserts.count() - before));
        assertThat(inserts.count() - before).isBetween(10.0, 20.0);
    }

    private void awaitMarket() {
        await().atMost(Duration.ofSeconds(40)).ignoreExceptions().untilAsserted(() -> {
            var entry = read("/api/leaderboard").get("entries").get(0);
            assertThat(entry.get("displayName").asString()).isEqualTo("Alice");
            assertThat(entry.get("cashMinor").asLong()).isEqualTo(995600);
            assertThat(entry.get("portfolioValueMinor").asLong()).isEqualTo(1000400);
            assertThat(read("/api/hype/PIN-ABCDEF").get("totals").get("likes").asLong()).isEqualTo(20);
        });
    }

    private void checkCandles() throws Exception {
        for (String interval : new String[]{"1m","5m","1h"}) {
            var candle = read("/api/candles/PIN-ABCDEF?interval=" + interval).get(0);
            assertThat(candle.get("trades").asInt()).isEqualTo(2);
            assertThat(candle.get("volume").asInt()).isEqualTo(4);
            assertThat(candle.get("open").asInt()).isEqualTo(1000);
            assertThat(candle.get("close").asInt()).isEqualTo(1200);
            Instant.parse(candle.get("openTime").asString());
        }
    }

    private String trade(long sequence, long price, Instant now, String timestampField) {
        return """
                {"eventId":"%s","eventType":"TradeExecuted","schemaVersion":1,
                 "tradeId":"%s","ticker":"PIN-ABCDEF","sequence":%d,"priceMinor":%d,"quantity":2,
                 "buyerId":"%s","sellerId":"%s","buyOrderId":"%s","sellOrderId":"%s",
                 "kind":"MATCH","occurredAt":"%s"}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), sequence, price, player, seller,
                UUID.randomUUID(), UUID.randomUUID(), now);
    }

    private ConfigurableApplicationContext start(int port) {
        var app = new SpringApplicationBuilder(MarketDataApplication.class).run(
                "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
                "--market.clickhouse.url=http://" + ch.getHost() + ":" + ch.getMappedPort(8123),
                "--market.clickhouse.username=market", "--market.clickhouse.password=test",
                "--spring.data.redis.host=" + redis.getHost(), "--spring.data.redis.port=" + redis.getMappedPort(6379),
                "--market.exchange-url=http://127.0.0.1:" + port, "--server.port=0",
                "--ADMIN_TOKEN=admin", "--INTERNAL_TOKEN=internal", "--logging.level.root=WARN",
                "--management.tracing.enabled=false", "--logging.structured.format.console=");
        address = "http://localhost:" + app.getEnvironment().getProperty("local.server.port");
        return app;
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(address + path)).timeout(Duration.ofSeconds(6)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode read(String path) throws Exception {
        var response = get(path);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private void commitLegacyCatalogOffsets() {
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                "bootstrap.servers", kafka.getBootstrapServers(), "group.id", "market-data-service",
                "enable.auto.commit", false), new StringDeserializer(), new StringDeserializer())) {
            var partitions = List.of(new TopicPartition("memes", 0), new TopicPartition("memes", 1),
                    new TopicPartition("memes", 2));
            consumer.assign(partitions);
            var offsets = new HashMap<TopicPartition, OffsetAndMetadata>();
            consumer.endOffsets(partitions).forEach((partition, offset) ->
                    offsets.put(partition, new OffsetAndMetadata(offset)));
            consumer.commitSync(offsets);
        }
    }

    private void createTopics(String... names) throws Exception {
        try (var admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            var topics = new ArrayList<NewTopic>();
            for (String name : names) {
                var topic = new NewTopic(name, 3, (short) 1);
                if (name.equals("memes")) {
                    topic.configs(Map.of("cleanup.policy", "compact"));
                }
                topics.add(topic);
                topics.add(new NewTopic(name + ".DLT", 3, (short) 1));
            }
            admin.createTopics(topics).all().get(30, TimeUnit.SECONDS);
        }
    }

    private void send(String topic, String key, String type, String body) throws Exception {
        try (var producer = new KafkaProducer<String, String>(
                Map.of("bootstrap.servers", kafka.getBootstrapServers()),
                new StringSerializer(), new StringSerializer())) {
            var record = new ProducerRecord<String, String>(topic, key, body);
            if (type != null) {
                record.headers().add("event-type", type.getBytes(UTF_8));
            }
            producer.send(record).get(10, TimeUnit.SECONDS);
        }
    }
}
