package io.lolance.notification.observability;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.support.AbstractIT;
import io.lolance.notification.support.TestAwait;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@DirtiesContext
class TracePropagationIT extends AbstractIT {

    private static final String BOT_TOKEN = "111111:TRACE_TEST_TOKEN";
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String TRACEPARENT = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";

    static WireMockServer telegramMock = new WireMockServer(0);

    static {
        telegramMock.start();
    }

    @DynamicPropertySource
    static void traceProps(DynamicPropertyRegistry registry) {
        registry.add("notification.sender", () -> "telegram");
        registry.add("notification.telegram.base-url", () -> "http://localhost:" + telegramMock.port());
        registry.add("notification.telegram.bot-token", () -> BOT_TOKEN);
        registry.add("notification.kafka.topics.trades", () -> "trades.trace.it");
        registry.add("notification.kafka.topics.news", () -> "news.trace.it");
        registry.add("notification.bus.exchange", () -> "notify.trace.exchange");
        registry.add("notification.bus.send-queue", () -> "notify.trace.send");
        registry.add("notification.bus.retry-exchange", () -> "notify.trace.retry.exchange");
        registry.add("notification.bus.dlq", () -> "notify.trace.dlq");
        registry.add("notification.bus.digest-delay", () -> "notify.trace.digest.delay");
        registry.add("management.tracing.enabled", () -> "true");
        registry.add("management.tracing.sampling.probability", () -> "1.0");
    }

    @Autowired
    ProducerFactory<String, Object> producerFactory;

    @Autowired
    DSLContext dsl;

    @Test
    void traceparentPropagatesFromKafkaThroughRabbitMqToTelegramHttp() throws Exception {
        UUID playerId = UUID.randomUUID();
        long chatId = Math.abs(playerId.getMostSignificantBits());
        dsl.insertInto(TELEGRAM_LINKS)
                .columns(TELEGRAM_LINKS.PLAYER_ID, TELEGRAM_LINKS.CHAT_ID)
                .values(playerId, chatId)
                .execute();
        dsl.insertInto(SUBSCRIPTIONS)
                .columns(SUBSCRIPTIONS.ID, SUBSCRIPTIONS.PLAYER_ID, SUBSCRIPTIONS.TYPE, SUBSCRIPTIONS.ACTIVE)
                .values(UUID.randomUUID(), playerId, "MY_TRADES", true)
                .execute();

        telegramMock.stubFor(WireMock.post("/bot" + BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.okJson("{\"ok\":true,\"result\":{\"message_id\":901}}")));

        var event = new TradeExecuted(
                UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), 1L,
                "TRACE", 5000L, 2L, playerId, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.Side.BUY, TradeExecuted.TradeKind.MATCH
        );
        var record = new ProducerRecord<String, Object>("trades.trace.it", "TRACE", event);
        record.headers().add("event-type", "TradeExecuted".getBytes(StandardCharsets.UTF_8));
        record.headers().add("traceparent", TRACEPARENT.getBytes(StandardCharsets.UTF_8));
        try (var producer = producerFactory.createProducer()) {
            producer.send(record).get(10, TimeUnit.SECONDS);
        }

        TestAwait.until("Telegram received sendMessage", Duration.ofSeconds(25), () ->
                !telegramMock.getAllServeEvents().isEmpty()
        );
        var req = telegramMock.getAllServeEvents().get(0).getRequest();
        org.assertj.core.api.Assertions.assertThat(req.getHeader("traceparent"))
                .startsWith("00-" + TRACE_ID + "-");
    }
}
