package io.lolance.crowdsimulator;

import io.lolance.crowdsimulator.catalog.MemeRegistry;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.junit.jupiter.Container;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
class CrowdIntegrationTest {
    @Container
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.0.0");

    @Test
    void replayAndLiveDelisting() throws Exception {
        createTopics("memes");
        send("memes", "BAD", "MemeListed", "invalid");
        send("memes", "OLD", "MemeListed", "{\"ticker\":\"OLD\"}");
        send("memes", "OLD", "MemeListed", "{}");
        send("memes", "OLD", "MemeDelisted", "{}");
        send("memes", "LIVE", "MemeListed", """
                {"eventId":"11111111-1111-1111-1111-111111111111","occurredAt":"2026-12-09T10:00:00Z",
                 "schemaVersion":1,"memeId":"22222222-2222-2222-2222-222222222222","ticker":"LIVE",
                 "title":"Live","imageUrl":"https://img.example/live.png","tags":["meme"],
                 "initialPriceMinor":1000,"totalShares":10000}
                """);
        var deliveries = new AtomicInteger();
        var obsolete = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/memes/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
            if (exchange.getRequestURI().getPath().contains("OLD")) {
                obsolete.incrementAndGet();
            }
            if (body.contains("crowd-simulator") && "internal".equals(exchange.getRequestHeaders()
                    .getFirst("X-Internal-Token"))) {
                deliveries.incrementAndGet();
            }
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
        try {
            for (int run = 0; run < 2; run++) {
                int before = deliveries.get();
                try (var app = start(server.getAddress().getPort())) {
                    var registry = app.getBean(MemeRegistry.class);
                    await().atMost(Duration.ofSeconds(30)).until(() -> registry.contains("LIVE")
                            && deliveries.get() > before);
                    assertThat(registry.snapshot()).hasSize(1);
                    assertThat(registry.contains("BAD")).isFalse();
                    assertThat(obsolete.get()).isZero();
                    var uri = URI.create("http://localhost:" + app.getEnvironment().getProperty("local.server.port")
                            + "/admin/viral/LIVE");
                    var request = HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.noBody());
                    try (var http = HttpClient.newHttpClient()) {
                        assertThat(http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode())
                                .isEqualTo(401);
                        assertThat(http.send(request.header("X-Admin-Token", "test").build(),
                                HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(202);
                    }
                    if (run == 1) {
                        send("memes", "LIVE", "MemeDelisted", """
                                {"eventId":"33333333-3333-3333-3333-333333333333","occurredAt":"2026-12-09T10:05:00Z",
                                 "schemaVersion":1,"memeId":"22222222-2222-2222-2222-222222222222","ticker":"LIVE",
                                 "reason":"BANNED","newsId":"44444444-4444-4444-4444-444444444444"}
                                """);
                        await().until(() -> !registry.contains("LIVE"));
                        await().pollDelay(Duration.ofMillis(200)).until(() -> registry.snapshot().isEmpty());
                        int done = deliveries.get();
                        await().during(Duration.ofMillis(350)).until(() -> deliveries.get() == done);
                    }
                }
            }
        } finally {
            server.stop(0);
        }
    }

    private ConfigurableApplicationContext start(int port) {
        return new SpringApplicationBuilder(CrowdSimulatorApplication.class).run(
                "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
                "--crowd.meme-url=http://127.0.0.1:" + port, "--crowd.tick-ms=100",
                "--ADMIN_TOKEN=test", "--INTERNAL_TOKEN=internal", "--server.port=0",
                "--logging.level.root=WARN", "--management.tracing.enabled=false");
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
            record.headers().add("event-type", type.getBytes(UTF_8));
            producer.send(record).get(10, TimeUnit.SECONDS);
        }
    }
}
