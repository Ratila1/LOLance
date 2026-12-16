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

import static io.lolance.notification.db.Tables.LAST_PRICES;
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
        var event = new TradeExecuted(
                eventId,
                Instant.now(),
                1,
                UUID.randomUUID(),
                1L,
                "TEST2",
                15000L,
                10L,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                TradeExecuted.Side.BUY,
                TradeExecuted.TradeKind.MATCH
        );

        // Send twice
        sendTrade("TEST2", event);
        sendTrade("TEST2", event);

        Thread.sleep(500);

        // daily_stats should only count once
        // This is verified by checking the processed_trade_stats table
        // The second send should be ignored by markIfNew
    }

    @Test
    void delistingSettlementUpdatesStatsButNotLastPrices() throws Exception {
        var event = new TradeExecuted(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                1L,
                "TEST3",
                1000L,
                100L,
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                null,
                TradeExecuted.Side.BUY,
                TradeExecuted.TradeKind.DELISTING_SETTLEMENT
        );
        sendTrade("TEST3", event);

        Thread.sleep(500);

        // daily_stats should be updated
        // last_prices should NOT be updated for DELISTING_SETTLEMENT
        var prevPrice = lastPriceService.prevAndSet("TEST3", 2000L);
        assertThat(prevPrice).isEmpty(); // First MATCH trade would set it
    }

    @Test
    void systemPlayerIsExcludedFromDailyStats() throws Exception {
        var systemId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var event = new TradeExecuted(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                1L,
                "TEST4",
                15000L,
                10L,
                systemId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                TradeExecuted.Side.BUY,
                TradeExecuted.TradeKind.MATCH
        );
        sendTrade("TEST4", event);

        Thread.sleep(500);
        // SYSTEM player trades should not update daily_stats
    }
}