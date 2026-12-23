package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class DigestClockTest {

    @Test
    void digestDayIsComputedInDigestZone() {
        var clock = Clock.fixed(Instant.parse("2026-12-10T16:00:00Z"), ZoneId.of("Europe/Minsk"));
        var props = createProps(ZoneId.of("Europe/Minsk"));
        var digestClock = new DigestClock(clock, props);

        // 16:00 UTC = 19:00 Minsk (UTC+3)
        assertThat(digestClock.digestDay()).isEqualTo("2026-12-10");
    }

    @Test
    void digestDayAtMidnightBoundary() {
        // 20:59 UTC = 23:59 Minsk (same day)
        var clock1 = Clock.fixed(Instant.parse("2026-12-10T20:59:00Z"), ZoneId.of("Europe/Minsk"));
        var props = createProps(ZoneId.of("Europe/Minsk"));
        var digestClock1 = new DigestClock(clock1, props);
        assertThat(digestClock1.digestDay()).isEqualTo("2026-12-10");

        // 21:01 UTC = 00:01 Minsk (next day)
        var clock2 = Clock.fixed(Instant.parse("2026-12-10T21:01:00Z"), ZoneId.of("Europe/Minsk"));
        var digestClock2 = new DigestClock(clock2, props);
        assertThat(digestClock2.digestDay()).isEqualTo("2026-12-11");
    }

    @Test
    void digestDayAcrossDstTransition() {
        // Test with Europe/Luxembourg which has DST
        var clock = Clock.fixed(Instant.parse("2026-03-29T22:00:00Z"), ZoneId.of("Europe/Luxembourg"));
        // 2026-03-29 22:00 UTC = 2026-03-30 00:00 CEST (DST starts)
        var props = createProps(ZoneId.of("Europe/Luxembourg"));
        var digestClock = new DigestClock(clock, props);
        
        String day = digestClock.digestDay();
        assertThat(day).isEqualTo("2026-03-30");
    }

    @Test
    void expirationToDeliveryTime() {
        // 16:00 UTC = 19:00 Minsk, delivery at 19:00 -> expiration ~0 (min 1000ms)
        var clock = Clock.fixed(Instant.parse("2026-12-10T16:00:00Z"), ZoneId.of("Europe/Minsk"));
        var props = createProps(ZoneId.of("Europe/Minsk"));
        var digestClock = new DigestClock(clock, props);

        long expiration = digestClock.expirationTo(LocalTime.of(19, 0));
        assertThat(expiration).isGreaterThanOrEqualTo(1000);
    }

    @Test
    void expirationToNextDayIfPastDeliveryTime() {
        // 17:00 UTC = 20:00 Minsk, past 19:00 delivery -> next day
        var clock = Clock.fixed(Instant.parse("2026-12-10T17:00:00Z"), ZoneId.of("Europe/Minsk"));
        var props = createProps(ZoneId.of("Europe/Minsk"));
        var digestClock = new DigestClock(clock, props);

        long expiration = digestClock.expirationTo(LocalTime.of(19, 0));
        // Should be ~23 hours
        assertThat(expiration).isBetween(22 * 60 * 60 * 1000L, 24 * 60 * 60 * 1000L);
    }

    @Test
    void isInCatchUpWindow() {
        // 18:54 UTC = 21:54 Minsk - outside window (window is 18:55-19:00 Minsk)
        var clock1 = Clock.fixed(Instant.parse("2026-12-10T18:54:00Z"), ZoneId.of("Europe/Minsk"));
        var props = createProps(ZoneId.of("Europe/Minsk"));
        var digestClock1 = new DigestClock(clock1, props);
        assertThat(digestClock1.isInCatchUpWindow()).isFalse();

        // 15:55 UTC = 18:55 Minsk - inside window
        var clock2 = Clock.fixed(Instant.parse("2026-12-10T15:55:00Z"), ZoneId.of("Europe/Minsk"));
        var digestClock2 = new DigestClock(clock2, props);
        assertThat(digestClock2.isInCatchUpWindow()).isTrue();

        // 15:59 UTC = 18:59 Minsk - inside window
        var clock3 = Clock.fixed(Instant.parse("2026-12-10T15:59:00Z"), ZoneId.of("Europe/Minsk"));
        var digestClock3 = new DigestClock(clock3, props);
        assertThat(digestClock3.isInCatchUpWindow()).isTrue();

        // 16:00 UTC = 19:00 Minsk - at delivery time, outside window
        var clock4 = Clock.fixed(Instant.parse("2026-12-10T16:00:00Z"), ZoneId.of("Europe/Minsk"));
        var digestClock4 = new DigestClock(clock4, props);
        assertThat(digestClock4.isInCatchUpWindow()).isFalse();
    }

    private NotificationProperties createProps(ZoneId zone) {
        var retry = new NotificationProperties.Retry(java.util.List.of(5000, 15000, 45000, 120000, 300000));
        var bus = new NotificationProperties.Bus("notify.exchange", "notify.send", "notify.retry.exchange", "notify.dlq", "notify.digest.delay");
        var digest = new NotificationProperties.Digest(zone, "0 55 18 * * *", LocalTime.of(19, 0), null, null);
        return new NotificationProperties("log", null, null, null, digest, retry, bus,
                "http://localhost:8081", "http://localhost:8083", "test-internal-token", null);
    }
}