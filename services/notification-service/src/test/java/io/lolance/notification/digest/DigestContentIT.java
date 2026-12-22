package io.lolance.notification.digest;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.support.AbstractIT;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static io.lolance.notification.db.Tables.DAILY_STATS;
import static io.lolance.notification.db.Tables.LAST_PRICES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DigestContentIT extends AbstractIT {

    static WireMockServer exchangeMock = new WireMockServer(0);
    static WireMockServer marketDataMock = new WireMockServer(0);

    static {
        exchangeMock.start();
        marketDataMock.start();
    }

    @DynamicPropertySource
    static void mockUrls(DynamicPropertyRegistry registry) {
        registry.add("notification.exchange-url", () -> "http://localhost:" + exchangeMock.port());
        registry.add("notification.market-data-url", () -> "http://localhost:" + marketDataMock.port());
    }

    @Autowired
    DSLContext dsl;

    @Autowired
    DigestContentBuilder builder;

    @Autowired
    DigestBatchCache batchCache;

    @Autowired
    NotificationProperties props;

    @BeforeEach
    void resetMocks() {
        exchangeMock.resetAll();
        marketDataMock.resetAll();
        batchCache.invalidate();
    }

    @Test
    void textContainsTradesVolumeBalanceAndTop3() {
        UUID playerId = UUID.randomUUID();
        LocalDate today = Instant.now().atZone(props.digest().zone()).toLocalDate();

        dsl.insertInto(DAILY_STATS)
                .columns(DAILY_STATS.DAY, DAILY_STATS.PLAYER_ID, DAILY_STATS.TRADES_COUNT, DAILY_STATS.VOLUME_MINOR)
                .values(today, playerId, 4, 250000L)
                .execute();

        exchangeMock.stubFor(WireMock.get("/internal/reconcile/portfolios")
                .willReturn(WireMock.okJson("""
                        [
                          {
                            "playerId": "%s",
                            "displayName": "Trader",
                            "kind": "HUMAN",
                            "balanceMinor": 950000,
                            "reservedMinor": 50000
                          }
                        ]
                        """.formatted(playerId))));

        marketDataMock.stubFor(WireMock.get(WireMock.urlPathEqualTo("/api/analytics/top-movers"))
                .willReturn(WireMock.okJson("""
                        {
                          "window": "1h",
                          "items": [
                            {"ticker": "STONKS", "changePct": 12.5, "lastPriceMinor": 15000, "hypeIndex": 1.0, "velocity": 0.1, "trend": "UP"},
                            {"ticker": "DOGE", "changePct": -3.2, "lastPriceMinor": 4200, "hypeIndex": 0.5, "velocity": 0.0, "trend": "DOWN"}
                          ]
                        }
                        """)));

        var notification = new SendNotification(
                "digest-" + playerId, UUID.randomUUID(), playerId, 123456789L,
                NotificationKind.DAILY_DIGEST, null, Instant.now(), 0
        );

        String text = builder.build(notification);

        assertThat(text).contains("10000.00 HYP");
        assertThat(text).contains("Сделок за день: 4");
        assertThat(text).contains("2500.00 HYP");
        assertThat(text).contains("$STONKS: 12.50% (150.00 HYP)");
        assertThat(text).contains("$DOGE: -3.20% (42.00 HYP)");
    }

    @Test
    void marketDataDownSkipsTopBlockOnly() {
        UUID playerId = UUID.randomUUID();
        exchangeMock.stubFor(WireMock.get("/internal/reconcile/portfolios")
                .willReturn(WireMock.okJson("""
                        [{"playerId": "%s", "displayName": "Trader", "kind": "HUMAN", "balanceMinor": 100000, "reservedMinor": 0}]
                        """.formatted(playerId))));
        marketDataMock.stubFor(WireMock.get(WireMock.urlPathEqualTo("/api/analytics/top-movers"))
                .willReturn(WireMock.serverError()));

        var notification = new SendNotification(
                "digest-" + playerId, UUID.randomUUID(), playerId, 123456789L,
                NotificationKind.DAILY_DIGEST, null, Instant.now(), 0
        );

        String text = builder.build(notification);

        assertThat(text).contains("1000.00 HYP");
        assertThat(text).doesNotContain("Топ-3 за час");
    }

    @Test
    void exchangeErrorThrowsRuntimeExceptionForRetry() {
        UUID playerId = UUID.randomUUID();
        exchangeMock.stubFor(WireMock.get("/internal/reconcile/portfolios")
                .willReturn(WireMock.serverError()));

        var notification = new SendNotification(
                "digest-" + playerId, UUID.randomUUID(), playerId, 123456789L,
                NotificationKind.DAILY_DIGEST, null, Instant.now(), 0
        );

        assertThatThrownBy(() -> builder.build(notification))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void oneExchangeCallServesManyPlayersInBatch() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        exchangeMock.stubFor(WireMock.get("/internal/reconcile/portfolios")
                .willReturn(WireMock.okJson("""
                        [
                          {"playerId": "%s", "displayName": "P1", "kind": "HUMAN", "balanceMinor": 100000, "reservedMinor": 0},
                          {"playerId": "%s", "displayName": "P2", "kind": "HUMAN", "balanceMinor": 200000, "reservedMinor": 0}
                        ]
                        """.formatted(p1, p2))));
        marketDataMock.stubFor(WireMock.get(WireMock.urlPathEqualTo("/api/analytics/top-movers"))
                .willReturn(WireMock.okJson("{\"window\":\"1h\",\"items\":[]}")));

        builder.build(new SendNotification("d1-" + p1, UUID.randomUUID(), p1, 1L, NotificationKind.DAILY_DIGEST, null, Instant.now(), 0));
        builder.build(new SendNotification("d2-" + p2, UUID.randomUUID(), p2, 2L, NotificationKind.DAILY_DIGEST, null, Instant.now(), 0));

        exchangeMock.verify(1, WireMock.getRequestedFor(WireMock.urlEqualTo("/internal/reconcile/portfolios")));
        marketDataMock.verify(1, WireMock.getRequestedFor(WireMock.urlPathEqualTo("/api/analytics/top-movers")));
    }

    @Test
    void listPositionsFromExchangeRenderPositionsAndPnl() {
        UUID playerId = UUID.randomUUID();
        String ticker = "LONG-MEME-16CHAR";
        dsl.insertInto(LAST_PRICES)
                .columns(LAST_PRICES.TICKER, LAST_PRICES.PRICE_MINOR)
                .values(ticker, 1500L)
                .onConflict(LAST_PRICES.TICKER)
                .doUpdate()
                .set(LAST_PRICES.PRICE_MINOR, 1500L)
                .execute();

        exchangeMock.stubFor(WireMock.get("/internal/reconcile/portfolios")
                .willReturn(WireMock.okJson("""
                        [
                          {
                            "playerId": "%s",
                            "displayName": "Trader",
                            "kind": "HUMAN",
                            "balanceMinor": 100000,
                            "reservedMinor": 0,
                            "positions": [
                              {
                                "ticker": "%s",
                                "quantity": 10,
                                "reservedQuantity": 2,
                                "avgPriceMinor": 1000
                              }
                            ]
                          }
                        ]
                        """.formatted(playerId, ticker))));
        marketDataMock.stubFor(WireMock.get(WireMock.urlPathEqualTo("/api/analytics/top-movers"))
                .willReturn(WireMock.okJson("{\"window\":\"1h\",\"items\":[]}")));

        String text = builder.build(new SendNotification(
                "digest-pos-" + playerId, UUID.randomUUID(), playerId, 123456789L,
                NotificationKind.DAILY_DIGEST, null, Instant.now(), 0
        ));

        assertThat(text).contains("Позиции:");
        assertThat(text).contains("$" + ticker + ": 12 шт");
        assertThat(text).contains("Итоговый P&L:").contains("+60.00 HYP");
    }
}
