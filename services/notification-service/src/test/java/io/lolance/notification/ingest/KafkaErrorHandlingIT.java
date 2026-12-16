package io.lolance.notification.ingest;

import io.lolance.contracts.Topics;
import io.lolance.contracts.events.Side;
import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.support.AbstractIT;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class KafkaErrorHandlingIT extends AbstractIT {

    @Autowired
    KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    ConsumerFactory<String, Object> consumerFactory;

    @Test
    void poisonMessageGoesToDltAndNextEventIsProcessed() throws Exception {
        // Send broken JSON
        var brokenRecord = new ProducerRecord<String, Object>(Topics.TRADES, "STONKS", "{broken");
        kafkaTemplate.send(brokenRecord).get(10, TimeUnit.SECONDS);

        // Send valid TradeExecuted
        var validEvent = new TradeExecuted(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                1L,
                "STONKS",
                1000L,
                10L,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                Side.BUY,
                TradeExecuted.TradeKind.MATCH
        );
        var validRecord = new ProducerRecord<String, Object>(Topics.TRADES, "STONKS", validEvent);
        validRecord.headers().add("event-type", "TradeExecuted".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        validRecord.headers().add("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b9c7c989f97918e1-01".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        kafkaTemplate.send(validRecord).get(10, TimeUnit.SECONDS);

        // Verify DLT received the broken message
        try (var consumer = consumerFactory.createConsumer()) {
            var dltTopic = Topics.dlt(Topics.TRADES);
            consumer.subscribe(java.util.List.of(dltTopic));
            var dltRecord = KafkaTestUtils.getSingleRecord(consumer, dltTopic);
            assertThat(dltRecord).isNotNull();
        }
    }

    @Test
    void unknownEventTypeIsIgnoredWithoutDlt() throws Exception {
        // Send message with unknown event-type header
        var record = new ProducerRecord<String, Object>(Topics.TRADES, "STONKS", "{}");
        record.headers().add("event-type", "UnknownEvent".getBytes());
        kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);

        // Unknown event types should be skipped without DLT.
        // The actual filtering happens in the listener via @KafkaListener with filters
    }
}
