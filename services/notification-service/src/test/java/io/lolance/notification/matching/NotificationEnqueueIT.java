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
        var playerId = UUID.randomUUID();
        String ticker = "OS" + UUID.randomUUID().toString().substring(0, 5).toUpperCase();
        var oneShotSubId = UUID.randomUUID();
        var recurringSubId = UUID.randomUUID();

        dsl.insertInto(io.lolance.notification.db.Tables.TELEGRAM_LINKS)
                .columns(io.lolance.notification.db.Tables.TELEGRAM_LINKS.PLAYER_ID,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID)
                .values(playerId, Math.abs(playerId.getMostSignificantBits()))
                .execute();

        dsl.insertInto(SUBSCRIPTIONS)
                .columns(SUBSCRIPTIONS.ID, SUBSCRIPTIONS.PLAYER_ID, SUBSCRIPTIONS.TYPE,
                        SUBSCRIPTIONS.TICKER, SUBSCRIPTIONS.THRESHOLD_MINOR, SUBSCRIPTIONS.ONE_SHOT, SUBSCRIPTIONS.ACTIVE)
                .values(oneShotSubId, playerId, "PRICE_ABOVE", ticker, 15000L, true, true)
                .values(recurringSubId, playerId, "PRICE_ABOVE", ticker, 15000L, false, true)
                .execute();

        // 1st trade above threshold sets base price without triggering crossing
        var ev1 = new TradeExecuted(UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), 1L,
                ticker, 16000L, 1L, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.Side.BUY, TradeExecuted.TradeKind.MATCH);
        // 2nd trade drops below threshold
        var ev2 = new TradeExecuted(UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), 2L,
                ticker, 14000L, 1L, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.Side.SELL, TradeExecuted.TradeKind.MATCH);
        // 3rd trade crosses above threshold -> both fire, oneShot becomes inactive
        var ev3 = new TradeExecuted(UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), 3L,
                ticker, 15500L, 1L, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.Side.BUY, TradeExecuted.TradeKind.MATCH);

        sendEvent("trades", ticker, ev1, "TradeExecuted");
        sendEvent("trades", ticker, ev2, "TradeExecuted");
        sendEvent("trades", ticker, ev3, "TradeExecuted");

        TestAwait.until("both subscriptions triggered on first crossing", Duration.ofSeconds(20),
                () -> dsl.fetchCount(NOTIFICATION_LOG, NOTIFICATION_LOG.EVENT_ID.eq(ev3.eventId())) == 2);

        assertThat(dsl.fetchCount(NOTIFICATION_LOG, NOTIFICATION_LOG.EVENT_ID.eq(ev1.eventId()))).isZero();
        Boolean oneShotActive = dsl.select(SUBSCRIPTIONS.ACTIVE)
                .from(SUBSCRIPTIONS)
                .where(SUBSCRIPTIONS.ID.eq(oneShotSubId))
                .fetchOne(SUBSCRIPTIONS.ACTIVE);
        assertThat(oneShotActive).isFalse();

        // Second crossing -> only recurring subscription fires
        var ev4 = new TradeExecuted(UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), 4L,
                ticker, 14000L, 1L, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.Side.SELL, TradeExecuted.TradeKind.MATCH);
        var ev5 = new TradeExecuted(UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), 5L,
                ticker, 16000L, 1L, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.Side.BUY, TradeExecuted.TradeKind.MATCH);
        sendEvent("trades", ticker, ev4, "TradeExecuted");
        sendEvent("trades", ticker, ev5, "TradeExecuted");

        TestAwait.until("recurring subscription triggered on second crossing", Duration.ofSeconds(20),
                () -> dsl.fetchCount(NOTIFICATION_LOG, NOTIFICATION_LOG.EVENT_ID.eq(ev5.eventId())) == 1);
        assertThat(dsl.fetchCount(NOTIFICATION_LOG,
                NOTIFICATION_LOG.SUBSCRIPTION_ID.eq(oneShotSubId).and(NOTIFICATION_LOG.EVENT_ID.eq(ev5.eventId())))).isZero();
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
        var playerWildcard = UUID.randomUUID();
        var playerTicker = UUID.randomUUID();
        var playerOther = UUID.randomUUID();
        String ticker = "NW" + UUID.randomUUID().toString().substring(0, 5).toUpperCase();

        for (var p : java.util.List.of(playerWildcard, playerTicker, playerOther)) {
            dsl.insertInto(io.lolance.notification.db.Tables.TELEGRAM_LINKS)
                    .columns(io.lolance.notification.db.Tables.TELEGRAM_LINKS.PLAYER_ID,
                            io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID)
                    .values(p, Math.abs(p.getMostSignificantBits()))
                    .execute();
        }

        UUID wildcardSub = UUID.randomUUID();
        UUID tickerSub = UUID.randomUUID();
        UUID otherSub = UUID.randomUUID();
        dsl.insertInto(SUBSCRIPTIONS)
                .columns(SUBSCRIPTIONS.ID, SUBSCRIPTIONS.PLAYER_ID, SUBSCRIPTIONS.TYPE,
                        SUBSCRIPTIONS.TICKER, SUBSCRIPTIONS.ONE_SHOT, SUBSCRIPTIONS.ACTIVE)
                .values(wildcardSub, playerWildcard, "NEWS", null, false, true)
                .values(tickerSub, playerTicker, "NEWS", ticker, false, true)
                .values(otherSub, playerOther, "NEWS", "OTHER", false, true)
                .execute();

        // Ticker-specific news notifies wildcard + matching ticker, NOT other ticker
        var tickerNews = new NewsPublished(
                UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), UUID.randomUUID(),
                ticker, NewsPublished.NewsType.TRENDING, "Test news", Instant.now()
        );
        sendEvent("news", ticker, tickerNews, "NewsPublished");

        TestAwait.until("wildcard and ticker subscribers notified", Duration.ofSeconds(20),
                () -> dsl.fetchCount(NOTIFICATION_LOG, NOTIFICATION_LOG.EVENT_ID.eq(tickerNews.eventId())) >= 2);
        assertThat(dsl.fetchCount(NOTIFICATION_LOG,
                NOTIFICATION_LOG.SUBSCRIPTION_ID.eq(otherSub).and(NOTIFICATION_LOG.EVENT_ID.eq(tickerNews.eventId())))).isZero();

        // General news (ticker == null) notifies ONLY wildcard subscribers
        var generalNews = new NewsPublished(
                UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), UUID.randomUUID(),
                null, NewsPublished.NewsType.MENTIONED, "General news", Instant.now()
        );
        sendEvent("news", generalNews.newsId().toString(), generalNews, "NewsPublished");

        TestAwait.until("wildcard subscriber notified for general news", Duration.ofSeconds(20),
                () -> dsl.fetchCount(NOTIFICATION_LOG,
                        NOTIFICATION_LOG.SUBSCRIPTION_ID.eq(wildcardSub).and(NOTIFICATION_LOG.EVENT_ID.eq(generalNews.eventId()))) == 1);
        Thread.sleep(500);
        assertThat(dsl.fetchCount(NOTIFICATION_LOG,
                NOTIFICATION_LOG.SUBSCRIPTION_ID.eq(tickerSub).and(NOTIFICATION_LOG.EVENT_ID.eq(generalNews.eventId())))).isZero();
    }
}