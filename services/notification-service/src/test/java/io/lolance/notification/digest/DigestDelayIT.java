package io.lolance.notification.digest;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.dispatch.SentNotificationRepository;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.support.AbstractIT;
import io.lolance.notification.support.TestAwait;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;
import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext
class DigestDelayIT extends AbstractIT {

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
    DigestClock clock;

    @Autowired
    DigestEnqueuer enqueuer;

    @Autowired
    DSLContext dsl;

    @Autowired
    SentNotificationRepository sentRepo;

    @Autowired
    RabbitAdmin rabbitAdmin;

    @Autowired
    Queue notifyDigestDelayQueue;

    @BeforeEach
    void resetMocks() {
        exchangeMock.resetAll();
        marketDataMock.resetAll();
    }

    @Test
    void enqueueImmediateDeliversManualDigestWithoutTxRace() {
        UUID playerId = UUID.randomUUID();
        UUID subId = UUID.randomUUID();
        dsl.insertInto(TELEGRAM_LINKS)
                .columns(TELEGRAM_LINKS.PLAYER_ID, TELEGRAM_LINKS.CHAT_ID)
                .values(playerId, Math.abs(playerId.getMostSignificantBits()))
                .execute();
        dsl.insertInto(SUBSCRIPTIONS)
                .columns(SUBSCRIPTIONS.ID, SUBSCRIPTIONS.PLAYER_ID, SUBSCRIPTIONS.TYPE, SUBSCRIPTIONS.ACTIVE)
                .values(subId, playerId, "DAILY_DIGEST", true)
                .execute();

        exchangeMock.stubFor(WireMock.get("/internal/reconcile/portfolios")
                .willReturn(WireMock.okJson("""
                        [{"playerId":"%s","displayName":"DigestUser","kind":"HUMAN","balanceMinor":500000,"reservedMinor":0}]
                        """.formatted(playerId))));
        marketDataMock.stubFor(WireMock.get(WireMock.urlPathEqualTo("/api/analytics/top-movers"))
                .willReturn(WireMock.okJson("{\"window\":\"1h\",\"items\":[]}")));

        String day = clock.digestDay();
        int enqueued = enqueuer.enqueueImmediate(day);
        assertThat(enqueued).isGreaterThanOrEqualTo(1);

        TestAwait.until("manual digest delivered", Duration.ofSeconds(15), () -> {
            var rows = dsl.select(io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.STATUS)
                    .from(io.lolance.notification.db.Tables.SENT_NOTIFICATIONS)
                    .where(io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.SUBSCRIPTION_ID.eq(subId))
                    .fetch(io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.STATUS);
            return rows.contains(SentNotificationStatus.SENT.name());
        });
    }

    @Test
    void catchUpOnStartupDoesNotDuplicateAlreadyScheduledDigest() {
        String day = clock.digestDay();
        int count1 = enqueuer.enqueueScheduled(day);
        int count2 = enqueuer.enqueueScheduled(day);

        assertThat(count2).isEqualTo(0);
    }

    @Test
    void catchUpWindowIsTrueBetween1855And1900AndFalseAfter1900() {
        ZoneId zone = ZoneId.of("Europe/Minsk");
        var props = createProps(zone);

        var at1857 = ZonedDateTime.of(2026, 12, 18, 18, 57, 0, 0, zone).toInstant();
        var at1905 = ZonedDateTime.of(2026, 12, 18, 19, 5, 0, 0, zone).toInstant();

        assertThat(new DigestClock(Clock.fixed(at1857, zone), props).isInCatchUpWindow()).isTrue();
        assertThat(new DigestClock(Clock.fixed(at1905, zone), props).isInCatchUpWindow()).isFalse();
    }

    @Test
    void digestDayIsComputedInDigestZone() {
        String day = clock.digestDay();
        var expectedZone = ZoneId.of("Europe/Minsk");
        var expectedDay = ZonedDateTime.now(Clock.system(expectedZone)).toLocalDate().toString();
        assertThat(day).isEqualTo(expectedDay);
    }

    @Test
    void digestDayAcrossDstTransitionIsStable() {
        var dstClock = Clock.system(ZoneId.of("Europe/Luxembourg"));
        var dstDigestClock = new DigestClock(dstClock, createProps(ZoneId.of("Europe/Luxembourg")));

        String day1 = dstDigestClock.digestDay();
        String day2 = dstDigestClock.digestDay();
        assertThat(day1).isEqualTo(day2);
    }

    @Test
    void digestExpirationDoesNotBlockOtherMessages() {
        assertThat(notifyDigestDelayQueue.getArguments()).doesNotContainKey("x-message-ttl");
        assertThat(notifyDigestDelayQueue.getArguments())
                .containsEntry("x-dead-letter-exchange", "notify.exchange")
                .containsEntry("x-dead-letter-routing-key", "send");
    }

    private NotificationProperties createProps(ZoneId zone) {
        var retry = new NotificationProperties.Retry(java.util.List.of(5000, 15000, 45000, 120000, 300000));
        var bus = new NotificationProperties.Bus("notify.exchange", "notify.send", "notify.retry.exchange", "notify.dlq", "notify.digest.delay");
        var digest = new NotificationProperties.Digest(zone, "0 55 18 * * *", LocalTime.of(19, 0), null, null);
        return new NotificationProperties("log", null, null, null, digest, retry, bus,
                "http://localhost:8081", "http://localhost:8083", "test-internal-token", null);
    }
}