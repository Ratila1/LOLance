package io.lolance.notification.ingest;

import io.lolance.contracts.Topics;
import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.support.AbstractIT;
import io.lolance.notification.support.TestAwait;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static io.lolance.notification.db.Tables.LAST_PRICES;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMetrics
@DirtiesContext
class KafkaErrorHandlingIT extends AbstractIT {

    @Autowired
    KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    ConsumerFactory<String, Object> consumerFactory;

    @Autowired
    DSLContext dsl;

    @Autowired
    MeterRegistry meterRegistry;

    @Test
    void poisonMessageGoesToDltAndNextEventIsProcessed() throws Exception {
        double beforeDlt = dltCount();
        String ticker = "DLT" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();

        // Send broken JSON
        var brokenRecord = new ProducerRecord<String, Object>(Topics.TRADES, ticker, "{broken");
        kafkaTemplate.send(brokenRecord).get(10, TimeUnit.SECONDS);

        // Send valid TradeExecuted right after
        var validEvent = new TradeExecuted(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                1L,
                ticker,
                1000L,
                10L,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                TradeExecuted.Side.BUY,
                TradeExecuted.TradeKind.MATCH
        );
        var validRecord = new ProducerRecord<String, Object>(Topics.TRADES, ticker, validEvent);
        validRecord.headers().add("event-type", "TradeExecuted".getBytes(StandardCharsets.UTF_8));
        validRecord.headers().add("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b9c7c989f97918e1-01".getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(validRecord).get(10, TimeUnit.SECONDS);

        // Verify DLT received the broken message
        try (var consumer = consumerFactory.createConsumer("dlt-verifier-" + UUID.randomUUID(), "client")) {
            var dltTopic = Topics.dlt(Topics.TRADES);
            consumer.subscribe(java.util.List.of(dltTopic));
            var dltRecord = KafkaTestUtils.getSingleRecord(consumer, dltTopic, Duration.ofSeconds(20));
            assertThat(dltRecord).isNotNull();
        }

        // Verify DLT metric incremented AND subsequent valid trade was processed
        assertThat(dltCount()).isGreaterThan(beforeDlt);
        TestAwait.until("valid trade processed after poison", Duration.ofSeconds(20),
                () -> dsl.fetchCount(LAST_PRICES, LAST_PRICES.TICKER.eq(ticker)) == 1);
    }

    @Test
    void unknownEventTypeIsIgnoredWithoutDlt() throws Exception {
        double beforeDlt = dltCount();
        String ticker = "UNK" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();

        // Send incompatible JSON with unknown event-type header
        var unknownRecord = new ProducerRecord<String, Object>(Topics.TRADES, ticker, "{\"occurredAt\":\"not-an-instant\"}");
        unknownRecord.headers().add("event-type", "SomeFutureEvent".getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(unknownRecord).get(10, TimeUnit.SECONDS);

        // Follow with a sentinel valid event to prove the listener moved past the unknown record
        var sentinel = new TradeExecuted(
                UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), 1L,
                ticker, 2500L, 1L, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.Side.BUY, TradeExecuted.TradeKind.MATCH
        );
        var sentinelRecord = new ProducerRecord<String, Object>(Topics.TRADES, ticker, sentinel);
        sentinelRecord.headers().add("event-type", "TradeExecuted".getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(sentinelRecord).get(10, TimeUnit.SECONDS);

        TestAwait.until("sentinel processed after unknown event-type", Duration.ofSeconds(20),
                () -> dsl.fetchCount(LAST_PRICES, LAST_PRICES.TICKER.eq(ticker)) == 1);
        assertThat(dltCount()).isEqualTo(beforeDlt);
    }

    @Test
    void kafkaConsumerLagMetricIsExportedToMicrometer() {
        TestAwait.until("kafka consumer lag metric registered", Duration.ofSeconds(15),
                () -> !meterRegistry.find("kafka.consumer.fetch.manager.records.lag.max").meters().isEmpty());
    }

    private double dltCount() {
        var counter = meterRegistry.find("kafka_dlt_messages_total")
                .tag("service", "notification-service")
                .tag("topic", Topics.TRADES)
                .counter();
        return counter != null ? counter.count() : 0.0;
    }
}
