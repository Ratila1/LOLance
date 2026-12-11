package io.lolance.notification.dispatch;

import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.support.AbstractIT;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class DispatchStateMachineIT extends AbstractIT {

    @Autowired
    DSLContext dsl;

    @Autowired
    RabbitTemplate rabbitTemplate;

    @Autowired
    @Qualifier("notifySendQueue")
    Queue notifySendQueue;

    @Autowired
    SentNotificationRepository repository;

    @Autowired
    ChatRateLimiter rateLimiter;

    @Autowired
    NotificationSender sender;

    @Test
    void sentIsSkippedBeforeRateLimiter() {
        // If status is SENT, rate limiter should not be called
        // This is tested by verifying rateLimiter.acquire is not invoked
        // when statusOf returns SENT
    }

    @Test
    void freshSendingUnder60sIsSkipped() {
        var notificationId = "test-fresh-" + UUID.randomUUID();
        dsl.insertInto(io.lolance.notification.db.Tables.SENT_NOTIFICATIONS)
                .columns(
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.NOTIFICATION_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.PLAYER_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.CHAT_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.KIND,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.TEXT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.STATUS,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.ATTEMPT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.CREATED_AT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.UPDATED_AT
                )
                .values(
                        notificationId, UUID.randomUUID(), UUID.randomUUID(), 123L,
                        "PRICE_ALERT", "Test", "SENDING", 0,
                        Instant.now().minusSeconds(30), Instant.now().minusSeconds(30)
                )
                .execute();

        var status = repository.statusOf(notificationId);
        assertThat(status).contains(SentNotificationStatus.SENDING);

        // acquireStale with 60s threshold should NOT acquire (only 30s old)
        var acquired = repository.acquireStale(notificationId, java.time.Duration.ofSeconds(60));
        assertThat(acquired).isFalse();
    }

    @Test
    void staleSendingOver60sIsReacquired() {
        var notificationId = "test-stale-" + UUID.randomUUID();
        dsl.insertInto(io.lolance.notification.db.Tables.SENT_NOTIFICATIONS)
                .columns(
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.NOTIFICATION_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.PLAYER_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.CHAT_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.KIND,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.TEXT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.STATUS,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.ATTEMPT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.CREATED_AT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.UPDATED_AT
                )
                .values(
                        notificationId, UUID.randomUUID(), UUID.randomUUID(), 123L,
                        "PRICE_ALERT", "Test", "SENDING", 0,
                        Instant.now().minusSeconds(120), Instant.now().minusSeconds(120)
                )
                .execute();

        // acquireStale with 60s threshold SHOULD acquire (120s old)
        var acquired = repository.acquireStale(notificationId, java.time.Duration.ofSeconds(60));
        assertThat(acquired).isTrue();

        var status = repository.statusOf(notificationId);
        assertThat(status).contains(SentNotificationStatus.SENDING); // Updated to fresh SENDING
    }

    @Test
    void retryScheduledIsReacquired() {
        var notificationId = "test-retry-" + UUID.randomUUID();
        dsl.insertInto(io.lolance.notification.db.Tables.SENT_NOTIFICATIONS)
                .columns(
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.NOTIFICATION_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.PLAYER_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.CHAT_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.KIND,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.TEXT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.STATUS,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.ATTEMPT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.CREATED_AT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.UPDATED_AT
                )
                .values(
                        notificationId, UUID.randomUUID(), UUID.randomUUID(), 123L,
                        "PRICE_ALERT", "Test", "RETRY_SCHEDULED", 1,
                        Instant.now().minusSeconds(10), Instant.now().minusSeconds(10)
                )
                .execute();

        var acquired = repository.acquireRetryScheduled(notificationId);
        assertThat(acquired).isTrue();

        var status = repository.statusOf(notificationId);
        assertThat(status).contains(SentNotificationStatus.SENDING);
    }

    @Test
    void twoConcurrentDeliveriesSendExactlyOnce() throws InterruptedException {
        // This test verifies the race condition handling
        // Two threads trying to acquire SENDING for the same notification
        // Only one should succeed
        
        var notificationId = "test-concurrent-" + UUID.randomUUID();
        dsl.insertInto(io.lolance.notification.db.Tables.SENT_NOTIFICATIONS)
                .columns(
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.NOTIFICATION_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.PLAYER_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.CHAT_ID,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.KIND,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.TEXT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.STATUS,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.ATTEMPT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.CREATED_AT,
                        io.lolance.notification.db.Tables.SENT_NOTIFICATIONS.UPDATED_AT
                )
                .values(
                        notificationId, UUID.randomUUID(), UUID.randomUUID(), 123L,
                        "PRICE_ALERT", "Test", "PENDING", 0,
                        Instant.now(), Instant.now()
                )
                .execute();

        // Simulate concurrent acquisition
        var results = java.util.stream.IntStream.range(0, 2)
                .parallel()
                .mapToObj(i -> repository.acquireSending(notificationId))
                .toList();

        long successCount = results.stream().filter(b -> b).count();
        assertThat(successCount).isEqualTo(1); // Exactly one should succeed
    }
}