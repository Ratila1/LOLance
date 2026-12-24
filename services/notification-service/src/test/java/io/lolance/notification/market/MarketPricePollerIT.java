package io.lolance.notification.market;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.domain.TradeEvent;
import io.lolance.notification.matching.SubscriptionMatchingService;
import io.lolance.notification.support.AbstractIT;
import io.lolance.notification.support.TestAwait;
import io.micrometer.core.instrument.MeterRegistry;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.UUID;

import static io.lolance.notification.db.Tables.LAST_MARKET_PRICES;
import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;
import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;
import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext
class MarketPricePollerIT extends AbstractIT {

    static WireMockServer marketDataMock = new WireMockServer(0);

    static {
        marketDataMock.start();
    }

    @DynamicPropertySource
    static void mockMarketDataUrl(DynamicPropertyRegistry registry) {
        registry.add("notification.market-data-url", () -> "http://localhost:" + marketDataMock.port());
    }

    @Autowired
    MarketPricePoller poller;

    @Autowired
    SubscriptionMatchingService matchingService;

    @Autowired
    DSLContext dsl;

    @Autowired
    MeterRegistry meterRegistry;

    @BeforeEach
    void resetMock() {
        marketDataMock.resetAll();
    }

    @Test
    void coldStartCrossingCooldownOneShotAndIsolationWorkEndToEnd() {
        UUID playerId = UUID.randomUUID();
        String ticker = "MKT" + UUID.randomUUID().toString().substring(0, 5).toUpperCase();
        UUID oneShotSub = UUID.randomUUID();
        UUID repeatSub = UUID.randomUUID();
        UUID tradeSub = UUID.randomUUID();

        dsl.insertInto(TELEGRAM_LINKS)
                .columns(TELEGRAM_LINKS.PLAYER_ID, TELEGRAM_LINKS.CHAT_ID)
                .values(playerId, Math.abs(playerId.getMostSignificantBits()))
                .execute();

        dsl.insertInto(SUBSCRIPTIONS)
                .columns(SUBSCRIPTIONS.ID, SUBSCRIPTIONS.PLAYER_ID, SUBSCRIPTIONS.TYPE,
                        SUBSCRIPTIONS.TICKER, SUBSCRIPTIONS.THRESHOLD_MINOR, SUBSCRIPTIONS.ONE_SHOT, SUBSCRIPTIONS.ACTIVE)
                .values(oneShotSub, playerId, "MARKET_PRICE_ABOVE", ticker, 15000L, true, true)
                .values(repeatSub, playerId, "MARKET_PRICE_ABOVE", ticker, 15000L, false, true)
                .values(tradeSub, playerId, "PRICE_ABOVE", ticker, 15000L, false, true)
                .execute();

        Instant t0 = Instant.parse("2026-12-23T10:00:00Z");

        // 1. Cold start: seeds last_market_prices without alerts
        stubQuotes(ticker, 14000L);
        poller.pollOnce(t0);
        assertThat(countSent(oneShotSub)).isZero();
        assertThat(countSent(repeatSub)).isZero();

        // 2. TradeExecuted must NOT trigger MARKET_PRICE_*
        var tradeEvent = new TradeEvent(
                UUID.randomUUID(), UUID.randomUUID(), ticker, 16000L, 1L,
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                TradeExecuted.TradeKind.MATCH, t0
        );
        var tradeNotifications = matchingService.matchTradeInTx(tradeEvent, OptionalLong.of(14000L));
        assertThat(tradeNotifications).hasSize(1);
        assertThat(tradeNotifications.getFirst().subscriptionId()).isEqualTo(tradeSub);
        assertThat(countSent(oneShotSub)).isZero();
        assertThat(countSent(repeatSub)).isZero();

        // 3. Fair price crosses threshold -> both market alerts fire, tradeSub is NOT triggered
        stubQuotes(ticker, 15500L);
        Instant t1 = t0.plusSeconds(5);
        poller.pollOnce(t1);

        TestAwait.until("both market price alerts delivered", Duration.ofSeconds(15), () ->
                hasSentStatus(oneShotSub, SentNotificationStatus.SENT)
                        && hasSentStatus(repeatSub, SentNotificationStatus.SENT));

        assertThat(dsl.select(SENT_NOTIFICATIONS.KIND)
                .from(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.SUBSCRIPTION_ID.eq(repeatSub))
                .fetchOne(SENT_NOTIFICATIONS.KIND))
                .isEqualTo(NotificationKind.MARKET_PRICE_ALERT.name());
        assertThat(dsl.select(SUBSCRIPTIONS.ACTIVE)
                .from(SUBSCRIPTIONS)
                .where(SUBSCRIPTIONS.ID.eq(oneShotSub))
                .fetchOne(SUBSCRIPTIONS.ACTIVE))
                .isFalse();
        assertThat(countSent(tradeSub)).isEqualTo(1);

        // 4. Dip below and re-cross within 5m cooldown -> skipped, cooldown metric increments
        stubQuotes(ticker, 14000L);
        poller.pollOnce(t1.plusSeconds(60));
        double cooldownBefore = meterRegistry.counter("notification_market_price_cooldown_skipped_total").count();

        stubQuotes(ticker, 15500L);
        poller.pollOnce(t1.plusSeconds(120));
        assertThat(countSent(repeatSub)).isEqualTo(1);
        assertThat(countSent(oneShotSub)).isEqualTo(1);
        assertThat(meterRegistry.counter("notification_market_price_cooldown_skipped_total").count())
                .isEqualTo(cooldownBefore + 1.0);

        // 5. Dip below and re-cross after > 5m -> repeatable alert fires again
        stubQuotes(ticker, 14000L);
        poller.pollOnce(t1.plusSeconds(320));
        stubQuotes(ticker, 15500L);
        poller.pollOnce(t1.plusSeconds(360));
        assertThat(countSent(repeatSub)).isEqualTo(2);
        assertThat(countSent(oneShotSub)).isEqualTo(1);
    }

    @Test
    void serviceUnavailableIncrementsPollErrorsWithoutCorruptingLastMarketPrices() {
        String ticker = "ERR" + UUID.randomUUID().toString().substring(0, 5).toUpperCase();
        stubQuotes(ticker, 12345L);
        poller.pollOnce(Instant.parse("2026-12-23T11:00:00Z"));

        double errorsBefore = meterRegistry.counter("notification_market_price_poll_errors_total").count();
        marketDataMock.stubFor(WireMock.get("/api/quotes")
                .willReturn(WireMock.serviceUnavailable()));

        poller.pollOnce(Instant.parse("2026-12-23T11:00:05Z"));

        assertThat(meterRegistry.counter("notification_market_price_poll_errors_total").count())
                .isEqualTo(errorsBefore + 1.0);
        assertThat(dsl.select(LAST_MARKET_PRICES.PRICE_MINOR)
                .from(LAST_MARKET_PRICES)
                .where(LAST_MARKET_PRICES.TICKER.eq(ticker))
                .fetchOne(LAST_MARKET_PRICES.PRICE_MINOR))
                .isEqualTo(12345L);
    }

    private void stubQuotes(String ticker, long fairPriceMinor) {
        marketDataMock.stubFor(WireMock.get("/api/quotes")
                .willReturn(WireMock.okJson("""
                        [{"ticker":"%s","lastPriceMinor":10000,"fairPriceMinor":%d,"hasTrades":false}]
                        """.formatted(ticker, fairPriceMinor))));
    }

    private int countSent(UUID subscriptionId) {
        return dsl.fetchCount(SENT_NOTIFICATIONS, SENT_NOTIFICATIONS.SUBSCRIPTION_ID.eq(subscriptionId));
    }

    private boolean hasSentStatus(UUID subscriptionId, SentNotificationStatus status) {
        return dsl.fetchExists(SENT_NOTIFICATIONS,
                SENT_NOTIFICATIONS.SUBSCRIPTION_ID.eq(subscriptionId)
                        .and(SENT_NOTIFICATIONS.STATUS.eq(status.name())));
    }
}
