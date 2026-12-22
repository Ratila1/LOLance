package io.lolance.notification.ingest;

import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.support.AbstractIT;
import io.lolance.notification.support.TestAwait;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static io.lolance.notification.db.Tables.DAILY_STATS;
import static io.lolance.notification.db.Tables.LAST_PRICES;
import static io.lolance.notification.db.Tables.PROCESSED_TRADE_STATS;
import static org.assertj.core.api.Assertions.assertThat;

class TradeIngestIT extends AbstractIT {

    @Autowired
    KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    io.lolance.notification.matching.DailyStatsService dailyStatsService;

    @Autowired
    io.lolance.notification.matching.LastPriceService lastPriceService;

    @Autowired
    io.lolance.notification.matching.ProcessedTradeStatsService processedTradeStats;

    @Autowired
    DSLContext dsl;

    private void sendTrade(String ticker, Object event) throws Exception {
        var record = new ProducerRecord<String, Object>("trades", ticker, event);
        record.headers().add("event-type", "TradeExecuted".getBytes(StandardCharsets.UTF_8));
        record.headers().add("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b9c7c989f97918e1-01".getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(record).get(5, TimeUnit.SECONDS);
    }

    @Test
    void firstMatchOnlyCachesPriceWithoutCrossing() throws Exception {
        var event = new TradeExecuted(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                1L,
                "TEST1",
                15000L,
                10L,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                TradeExecuted.Side.BUY,
                TradeExecuted.TradeKind.MATCH
        );
        sendTrade("TEST1", event);

        // Wait until the async listener has cached the first price
        TestAwait.until("last price for TEST1", Duration.ofSeconds(20),
                () -> dsl.fetchCount(LAST_PRICES, LAST_PRICES.TICKER.eq("TEST1")) == 1);

        // First trade should not have a previous price
        var prevPrice = lastPriceService.prevAndSet("TEST1", 16000L);
        assertThat(prevPrice).isEqualTo(java.util.OptionalLong.of(15000L));
    }

    @Test
    void redeliveredEventIdDoesNotDoubleDailyStats() throws Exception {
        var eventId = UUID.randomUUID();
        var buyerId = UUID.randomUUID();
        var sellerId = UUID.randomUUID();
        var occurredAt = Instant.now();
        var event = new TradeExecuted(
                eventId,
                occurredAt,
                1,
                UUID.randomUUID(),
                1L,
                "TEST2",
                15000L,
                10L,
                buyerId,
                sellerId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                TradeExecuted.Side.BUY,
                TradeExecuted.TradeKind.MATCH
        );

        sendTrade("TEST2", event);
        sendTrade("TEST2", event);

        TestAwait.until("processed_trade_stats for TEST2", Duration.ofSeconds(20),
                () -> dsl.fetchCount(PROCESSED_TRADE_STATS, PROCESSED_TRADE_STATS.EVENT_ID.eq(eventId)) == 1);
        Thread.sleep(500);

        var buyerStats = dsl.select(DAILY_STATS.TRADES_COUNT, DAILY_STATS.VOLUME_MINOR)
                .from(DAILY_STATS)
                .where(DAILY_STATS.PLAYER_ID.eq(buyerId))
                .fetchOne();
        assertThat(buyerStats).isNotNull();
        assertThat(buyerStats.get(DAILY_STATS.TRADES_COUNT)).isEqualTo(1);
        assertThat(buyerStats.get(DAILY_STATS.VOLUME_MINOR)).isEqualTo(150_000L);

        var sellerStats = dsl.select(DAILY_STATS.TRADES_COUNT, DAILY_STATS.VOLUME_MINOR)
                .from(DAILY_STATS)
                .where(DAILY_STATS.PLAYER_ID.eq(sellerId))
                .fetchOne();
        assertThat(sellerStats).isNotNull();
        assertThat(sellerStats.get(DAILY_STATS.TRADES_COUNT)).isEqualTo(1);
        assertThat(sellerStats.get(DAILY_STATS.VOLUME_MINOR)).isEqualTo(150_000L);
    }

    @Test
    void delistingSettlementUpdatesStatsButNotLastPrices() throws Exception {
        var eventId = UUID.randomUUID();
        var buyerId = UUID.randomUUID();
        var sellerId = UUID.randomUUID();
        var event = new TradeExecuted(
                eventId,
                Instant.now(),
                1,
                UUID.randomUUID(),
                1L,
                "TEST3",
                1000L,
                100L,
                buyerId,
                sellerId,
                null,
                null,
                TradeExecuted.Side.BUY,
                TradeExecuted.TradeKind.DELISTING_SETTLEMENT
        );
        sendTrade("TEST3", event);

        TestAwait.until("processed_trade_stats for TEST3", Duration.ofSeconds(20),
                () -> dsl.fetchCount(PROCESSED_TRADE_STATS, PROCESSED_TRADE_STATS.EVENT_ID.eq(eventId)) == 1);

        var sellerStats = dsl.select(DAILY_STATS.TRADES_COUNT, DAILY_STATS.VOLUME_MINOR)
                .from(DAILY_STATS)
                .where(DAILY_STATS.PLAYER_ID.eq(sellerId))
                .fetchOne();
        assertThat(sellerStats).isNotNull();
        assertThat(sellerStats.get(DAILY_STATS.TRADES_COUNT)).isEqualTo(1);
        assertThat(sellerStats.get(DAILY_STATS.VOLUME_MINOR)).isEqualTo(100_000L);

        // last_prices should NOT be updated for DELISTING_SETTLEMENT
        assertThat(dsl.fetchCount(LAST_PRICES, LAST_PRICES.TICKER.eq("TEST3"))).isZero();
        var prevPrice = lastPriceService.prevAndSet("TEST3", 2000L);
        assertThat(prevPrice).isEmpty();
    }

    @Test
    void systemPlayerIsExcludedFromDailyStats() throws Exception {
        var eventId = UUID.randomUUID();
        var systemId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var sellerId = UUID.randomUUID();
        var event = new TradeExecuted(
                eventId,
                Instant.now(),
                1,
                UUID.randomUUID(),
                1L,
                "TEST4",
                15000L,
                10L,
                systemId,
                sellerId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                TradeExecuted.Side.BUY,
                TradeExecuted.TradeKind.MATCH
        );
        sendTrade("TEST4", event);

        TestAwait.until("processed_trade_stats for TEST4", Duration.ofSeconds(20),
                () -> dsl.fetchCount(PROCESSED_TRADE_STATS, PROCESSED_TRADE_STATS.EVENT_ID.eq(eventId)) == 1);

        assertThat(dsl.fetchCount(DAILY_STATS, DAILY_STATS.PLAYER_ID.eq(systemId))).isZero();
        var sellerStats = dsl.select(DAILY_STATS.TRADES_COUNT, DAILY_STATS.VOLUME_MINOR)
                .from(DAILY_STATS)
                .where(DAILY_STATS.PLAYER_ID.eq(sellerId))
                .fetchOne();
        assertThat(sellerStats).isNotNull();
        assertThat(sellerStats.get(DAILY_STATS.TRADES_COUNT)).isEqualTo(1);
    }

    @Test
    void sixteenCharTickerTradeIsPersistedToLastPrices() throws Exception {
        String ticker = "MEME-TICKER-16CH";
        var event = new TradeExecuted(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                1L,
                ticker,
                2500L,
                5L,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                TradeExecuted.Side.BUY,
                TradeExecuted.TradeKind.MATCH
        );
        sendTrade(ticker, event);

        TestAwait.until("last price for 16-char ticker", Duration.ofSeconds(20),
                () -> dsl.fetchCount(LAST_PRICES, LAST_PRICES.TICKER.eq(ticker)) == 1);
    }
}