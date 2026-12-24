package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RetryRouterTest {

    private RetryRouter createRouter() {
        var retry = new NotificationProperties.Retry(List.of(5000, 15000, 45000, 120000, 300000));
        var bus = new NotificationProperties.Bus("notify.exchange", "notify.send", "notify.retry.exchange", "notify.dlq", "notify.digest.delay");
        var props = new NotificationProperties("log", null, null, null, null, retry, bus,
                "http://localhost:8081", "http://localhost:8083", "test-internal-token", null);
        return new RetryRouter(null, props);
    }

    @Test
    void attemptMapsToQueue() {
        var router = createRouter();
        assertThat(router.routeForAttempt(0)).isEqualTo("notify.send.retry.5s");
        assertThat(router.routeForAttempt(1)).isEqualTo("notify.send.retry.15s");
        assertThat(router.routeForAttempt(2)).isEqualTo("notify.send.retry.45s");
        assertThat(router.routeForAttempt(3)).isEqualTo("notify.send.retry.2m");
        assertThat(router.routeForAttempt(4)).isEqualTo("notify.send.retry.5m");
    }

    @Test
    void retryAfterThreeGoesTo5sAndTenGoesTo15s() {
        var router = createRouter();
        assertThat(router.route(null, 0, 3)).isEqualTo("notify.send.retry.5s");
        assertThat(router.route(null, 0, 10)).isEqualTo("notify.send.retry.15s");
    }

    @Test
    void retryAfterHugeGoesTo5m() {
        var router = createRouter();
        assertThat(router.route(null, 0, 200)).isEqualTo("notify.send.retry.5m");
    }

    @Test
    void jitteredExpirationMsWithinBounds() {
        var router = createRouter();
        int baseMs = 5000;
        for (int i = 0; i < 100; i++) {
            int jittered = router.jitteredExpirationMs(baseMs);
            assertThat(jittered).isBetween(1000, (int)(baseMs * 1.15) + 1);
        }
    }

    @Test
    void jitteredExpirationMsNotLessThan1000() {
        var router = createRouter();
        // Even with negative jitter, should not go below 1000
        int baseMs = 2000;
        for (int i = 0; i < 100; i++) {
            int jittered = router.jitteredExpirationMs(baseMs);
            assertThat(jittered).isGreaterThanOrEqualTo(1000);
        }
    }
}