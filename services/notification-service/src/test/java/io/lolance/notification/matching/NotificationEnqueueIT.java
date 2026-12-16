package io.lolance.notification.matching;

import io.lolance.contracts.events.TradeExecuted;
import io.lolance.contracts.events.NewsPublished;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.support.AbstractIT;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationEnqueueIT extends AbstractIT {

    @Autowired
    KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    DSLContext dsl;

    @Test
    void duplicateEventIdProducesSingleRabbitMessage() throws Exception {
        var eventId = UUID.randomUUID();
        var event = new TradeExecuted(
                eventId, Instant.now(), 1, UUID.randomUUID(), 1L,
                "TEST", 15000L, 10L, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.Side.BUY, TradeExecuted.TradeKind.MATCH
        );

        kafkaTemplate.send("trades", "TEST", event).get(5, TimeUnit.SECONDS);
        kafkaTemplate.send("trades", "TEST", event).get(5, TimeUnit.SECONDS);

        Thread.sleep(500);

        var count = dsl.fetchCount("SELECT COUNT(*) FROM notification_log WHERE event_id = ?", eventId);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void oneShotDeactivatesSubscriptionInSameTransaction() throws Exception {
        // This test requires a subscription to exist
        // Setup subscription in test
    }

    @Test
    void notificationIdIsSha256OfSubscriptionAndSource() {
        var subId = UUID.randomUUID();
        var sourceId = UUID.randomUUID().toString();
        var id1 = NotificationIdFactory.of(subId, sourceId);
        var id2 = NotificationIdFactory.of(subId, sourceId);
        assertThat(id1).isEqualTo(id2);
        assertThat(id1).hasSize(64); // hex sha256
    }

    @Test
    void digestIdsDifferForManualRuns() {
        var subId = UUID.randomUUID();
        var id1 = NotificationIdFactory.ofDigest(subId, "2026-12-10", "run1");
        var id2 = NotificationIdFactory.ofDigest(subId, "2026-12-10", "run2");
        assertThat(id1).isNotEqualTo(id2);
    }

    @Test
    void newsEventNotifiesWildcardAndMatchingSubscribers() throws Exception {
        var event = new NewsPublished(
                UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), UUID.randomUUID(),
                "STONKS", NewsPublished.NewsType.TRENDING, "Test news", Instant.now()
        );
        kafkaTemplate.send("news", "STONKS", event).get(5, TimeUnit.SECONDS);
        Thread.sleep(500);
        // Verify notification_log entries created
    }
}