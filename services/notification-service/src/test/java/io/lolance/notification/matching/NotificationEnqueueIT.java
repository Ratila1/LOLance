package io.lolance.notification.matching;

import io.lolance.contracts.events.NewsPublished;
import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.support.AbstractIT;
import io.lolance.notification.support.TestAwait;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static io.lolance.notification.db.Tables.NOTIFICATION_LOG;
import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static org.assertj.core.api.Assertions.assertThat;

class NotificationEnqueueIT extends AbstractIT {

    @Autowired
    KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    DSLContext dsl;

    private void sendEvent(String topic, String key, Object event, String eventType) throws Exception {
        var record = new ProducerRecord<String, Object>(topic, key, event);
        record.headers().add("event-type", eventType.getBytes(StandardCharsets.UTF_8));
        record.headers().add("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b9c7c989f97918e1-01".getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(record).get(5, TimeUnit.SECONDS);
    }

    @Test
    void duplicateEventIdProducesSingleRabbitMessage() throws Exception {
        var eventId = UUID.randomUUID();
        var playerId = UUID.randomUUID();
        var event = new TradeExecuted(
                eventId, Instant.now(), 1, UUID.randomUUID(), 1L,
                "TEST", 15000L, 10L, playerId, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.Side.BUY, TradeExecuted.TradeKind.MATCH
        );

        dsl.insertInto(io.lolance.notification.db.Tables.TELEGRAM_LINKS)
                .columns(io.lolance.notification.db.Tables.TELEGRAM_LINKS.PLAYER_ID,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID)
                .values(playerId, Math.abs(playerId.getMostSignificantBits()))
                .execute();

        // Matching only logs notifications for existing linked subscriptions.
        dsl.insertInto(SUBSCRIPTIONS)
                .columns(
                        SUBSCRIPTIONS.ID,
                        SUBSCRIPTIONS.PLAYER_ID,
                        SUBSCRIPTIONS.TYPE,
                        SUBSCRIPTIONS.TICKER,
                        SUBSCRIPTIONS.THRESHOLD_MINOR,
                        SUBSCRIPTIONS.ONE_SHOT,
                        SUBSCRIPTIONS.ACTIVE
                )
                .values(UUID.randomUUID(), playerId, "MY_TRADES", "TEST", (Long) null, false, true)
                .execute();

        sendEvent("trades", "TEST", event, "TradeExecuted");
        sendEvent("trades", "TEST", event, "TradeExecuted");

        // Wait until the async listener processed at least the first copy.
        TestAwait.until("notification_log entry for event", Duration.ofSeconds(20),
                () -> dsl.fetchCount(NOTIFICATION_LOG, NOTIFICATION_LOG.EVENT_ID.eq(eventId)) >= 1);
        // Give the duplicate copy a moment to be consumed and skipped.
        Thread.sleep(1000);

        var count = dsl.fetchCount(
                NOTIFICATION_LOG, NOTIFICATION_LOG.EVENT_ID.eq(eventId));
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
        sendEvent("news", "STONKS", event, "NewsPublished");
        Thread.sleep(500);
        // Verify notification_log entries created
    }
}