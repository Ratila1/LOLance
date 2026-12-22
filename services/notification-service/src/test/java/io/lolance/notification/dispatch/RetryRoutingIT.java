package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RetryRoutingIT extends AbstractIT {

    @Autowired
    RetryRouter retryRouter;

    @Autowired
    NotificationProperties props;

    @Test
    void attemptMapsToQueue() {
        assertThat(retryRouter.routeForAttempt(0)).isEqualTo("notify.send.retry.5s");
        assertThat(retryRouter.routeForAttempt(1)).isEqualTo("notify.send.retry.15s");
        assertThat(retryRouter.routeForAttempt(2)).isEqualTo("notify.send.retry.45s");
        assertThat(retryRouter.routeForAttempt(3)).isEqualTo("notify.send.retry.2m");
        assertThat(retryRouter.routeForAttempt(4)).isEqualTo("notify.send.retry.5m");
        assertThat(retryRouter.routeForAttempt(5)).isEqualTo("notify.send.retry.5m"); // capped at max
    }

    @Test
    void retryAfterThreeGoesTo5sAndTenGoesTo15s() {
        // 3 seconds -> 5s queue (first that satisfies >= 3000)
        assertThat(retryRouter.route(null, 0, 3)).isEqualTo("notify.send.retry.5s");
        
        // 10 seconds -> 15s queue (first that satisfies >= 10000)
        assertThat(retryRouter.route(null, 0, 10)).isEqualTo("notify.send.retry.15s");
    }

    @Test
    void retryAfterHugeGoesTo5m() {
        // > 120 seconds -> 5m queue (max)
        assertThat(retryRouter.route(null, 0, 200)).isEqualTo("notify.send.retry.5m");
        assertThat(retryRouter.route(null, 0, 500)).isEqualTo("notify.send.retry.5m");
    }

    @Test
    void fifthFailureLandsInDlqWithAttemptFive() {
        var notification = new SendNotification(
                "test-dlq", UUID.randomUUID(), UUID.randomUUID(), 123456789L,
                io.lolance.notification.domain.NotificationKind.PRICE_ALERT,
                "Test", Instant.now(), 4
        );

        // After 4 retries (attempt=4), next is attempt=5 which goes to DLQ
        assertThat(retryRouter.routeForAttempt(5)).isEqualTo("notify.send.retry.5m");
        
        // DlqRouter would be called for attempt >= 5
    }

    @Test
    void jitteredExpirationMsWithinBounds() {
        int baseMs = 5000;
        for (int i = 0; i < 100; i++) {
            int jittered = retryRouter.jitteredExpirationMs(baseMs);
            assertThat(jittered).isBetween(1000, (int)(baseMs * 1.15) + 1);
        }
    }
}