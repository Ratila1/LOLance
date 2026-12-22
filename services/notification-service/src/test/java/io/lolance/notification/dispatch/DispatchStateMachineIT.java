package io.lolance.notification.dispatch;

import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.support.AbstractIT;
import io.lolance.notification.support.TestAwait;
import io.micrometer.core.instrument.MeterRegistry;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;
import static org.assertj.core.api.Assertions.assertThat;

@AutoConfigureMetrics
class DispatchStateMachineIT extends AbstractIT {

    @Autowired
    DSLContext dsl;

    @Autowired
    RabbitTemplate rabbitTemplate;

    @Autowired
    NotificationPublisher publisher;

    @Autowired
    @Qualifier("notifySendQueue")
    Queue notifySendQueue;

    @Autowired
    SentNotificationRepository repository;

    @Autowired
    ChatRateLimiter rateLimiter;

    @Autowired
    NotificationSender sender;

    @Autowired
    MeterRegistry meterRegistry;

    @Autowired
    StaleNotificationRecoverySweeper staleRecoverySweeper;

    @Test
    void sentIsSkippedBeforeRateLimiter() {
        var notificationId = "test-sent-" + UUID.randomUUID();
        var subId = UUID.randomUUID();
        var playerId = UUID.randomUUID();
        dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(SENT_NOTIFICATIONS.NOTIFICATION_ID, SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID, SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND, SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.STATUS, SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.CREATED_AT, SENT_NOTIFICATIONS.UPDATED_AT)
                .values(notificationId, subId, playerId, 123L,
                        "PRICE_ALERT", "Test", "SENT", 0,
                        Instant.now(), Instant.now())
                .execute();

        double beforeDedup = meterRegistry.counter("notification_dedup_skipped_total").count();
        double beforeSent = meterRegistry.counter("notification_log_sent_total", "kind", "PRICE_ALERT").count();

        publisher.publish(new SendNotification(
                notificationId, subId, playerId, 123L,
                NotificationKind.PRICE_ALERT, "Test", Instant.now(), 0));

        TestAwait.until("dedup skipped incremented for SENT", Duration.ofSeconds(15),
                () -> meterRegistry.counter("notification_dedup_skipped_total").count() > beforeDedup);
        assertThat(meterRegistry.counter("notification_log_sent_total", "kind", "PRICE_ALERT").count())
                .isEqualTo(beforeSent);
    }

    @Test
    void freshSendingUnder60sIsSkipped() {
        var notificationId = "test-fresh-" + UUID.randomUUID();
        var subId = UUID.randomUUID();
        var playerId = UUID.randomUUID();
        dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(SENT_NOTIFICATIONS.NOTIFICATION_ID, SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID, SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND, SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.STATUS, SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.CREATED_AT, SENT_NOTIFICATIONS.UPDATED_AT)
                .values(notificationId, subId, playerId, 123L,
                        "PRICE_ALERT", "Test", "SENDING", 0,
                        Instant.now().minusSeconds(30), Instant.now().minusSeconds(30))
                .execute();

        assertThat(repository.acquireStale(notificationId, Duration.ofSeconds(60))).isFalse();

        double beforeDedup = meterRegistry.counter("notification_dedup_skipped_total").count();
        publisher.publish(new SendNotification(
                notificationId, subId, playerId, 123L,
                NotificationKind.PRICE_ALERT, "Test", Instant.now(), 0));

        TestAwait.until("dedup skipped incremented for fresh SENDING", Duration.ofSeconds(15),
                () -> meterRegistry.counter("notification_dedup_skipped_total").count() > beforeDedup);
        assertThat(repository.statusOf(notificationId)).contains(SentNotificationStatus.SENDING);
    }

    @Test
    void staleSendingOver60sIsReacquiredAndDelivered() {
        var notificationId = "test-stale-" + UUID.randomUUID();
        var subId = UUID.randomUUID();
        var playerId = UUID.randomUUID();
        dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(SENT_NOTIFICATIONS.NOTIFICATION_ID, SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID, SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND, SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.STATUS, SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.CREATED_AT, SENT_NOTIFICATIONS.UPDATED_AT)
                .values(notificationId, subId, playerId, 123L,
                        "PRICE_ALERT", "Test", "SENDING", 0,
                        Instant.now().minusSeconds(120), Instant.now().minusSeconds(120))
                .execute();

        publisher.publish(new SendNotification(
                notificationId, subId, playerId, 123L,
                NotificationKind.PRICE_ALERT, "Test", Instant.now(), 0));

        TestAwait.until("stale SENDING reacquired and marked SENT", Duration.ofSeconds(15),
                () -> repository.statusOf(notificationId).map(s -> s == SentNotificationStatus.SENT).orElse(false));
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

    @Test
    void staleSendingOver60sIsRecoveredBySweeperAndDelivered() {
        var notificationId = "test-sweeper-send-" + UUID.randomUUID();
        var subId = UUID.randomUUID();
        var playerId = UUID.randomUUID();
        dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(SENT_NOTIFICATIONS.NOTIFICATION_ID, SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID, SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND, SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.STATUS, SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.CREATED_AT, SENT_NOTIFICATIONS.UPDATED_AT)
                .values(notificationId, subId, playerId, 123L,
                        "PRICE_ALERT", "Sweeper Test", "SENDING", 0,
                        Instant.now().minusSeconds(120), Instant.now().minusSeconds(120))
                .execute();

        int recovered = staleRecoverySweeper.recoverStale();
        assertThat(recovered).isGreaterThanOrEqualTo(1);

        TestAwait.until("sweeper recovered SENDING and marked SENT with sent_at", Duration.ofSeconds(15),
                () -> repository.statusOf(notificationId).map(s -> s == SentNotificationStatus.SENT).orElse(false));

        var record = repository.findById(notificationId).orElseThrow();
        assertThat(record.getSentAt()).isNotNull();
        assertThat(record.getInDlq()).isFalse();
    }

    @Test
    void staleSendingAtMaxAttemptsIsRecoveredToDlq() {
        var notificationId = "test-sweeper-dlq-" + UUID.randomUUID();
        var subId = UUID.randomUUID();
        var playerId = UUID.randomUUID();
        dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(SENT_NOTIFICATIONS.NOTIFICATION_ID, SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID, SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND, SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.STATUS, SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.CREATED_AT, SENT_NOTIFICATIONS.UPDATED_AT)
                .values(notificationId, subId, playerId, 123L,
                        "PRICE_ALERT", "Sweeper DLQ Test", "SENDING", 5,
                        Instant.now().minusSeconds(120), Instant.now().minusSeconds(120))
                .execute();

        int recovered = staleRecoverySweeper.recoverStale();
        assertThat(recovered).isGreaterThanOrEqualTo(1);

        var record = repository.findById(notificationId).orElseThrow();
        assertThat(record.getStatus()).isEqualTo(SentNotificationStatus.FAILED_PERMANENT.name());
        assertThat(record.getInDlq()).isTrue();
        assertThat(record.getError()).contains("max attempts");
    }
}