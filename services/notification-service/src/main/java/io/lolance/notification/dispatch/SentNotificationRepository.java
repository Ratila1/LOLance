package io.lolance.notification.dispatch;

import io.lolance.notification.domain.SentNotificationStatus;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;
import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;

@Repository
public class SentNotificationRepository {

    private final DSLContext dsl;

    public SentNotificationRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public Optional<SentNotificationStatus> statusOf(String notificationId) {
        return dsl.select(SENT_NOTIFICATIONS.STATUS)
                .from(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .fetchOptionalInto(SentNotificationStatus.class);
    }

    public boolean acquireSending(String notificationId) {
        int updated = dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.SENDING.name())
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .and(SENT_NOTIFICATIONS.STATUS.in(
                        SentNotificationStatus.PENDING.name(),
                        SentNotificationStatus.RETRY_SCHEDULED.name()
                ))
                .execute();
        return updated == 1;
    }

    public boolean acquireStale(String notificationId, Duration staleThreshold) {
        Instant threshold = Instant.now().minus(staleThreshold);
        int updated = dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.SENDING.name())
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .and(SENT_NOTIFICATIONS.STATUS.eq(SentNotificationStatus.SENDING.name()))
                .and(SENT_NOTIFICATIONS.UPDATED_AT.lessThan(threshold))
                .execute();
        return updated == 1;
    }

    public boolean acquireRetryScheduled(String notificationId) {
        int updated = dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.SENDING.name())
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .and(SENT_NOTIFICATIONS.STATUS.eq(SentNotificationStatus.RETRY_SCHEDULED.name()))
                .execute();
        return updated == 1;
    }

    public void markSent(String notificationId, long telegramMessageId) {
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.SENT.name())
                .set(SENT_NOTIFICATIONS.TELEGRAM_MESSAGE_ID, telegramMessageId)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    public void markRetryScheduled(String notificationId) {
        dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(
                        SENT_NOTIFICATIONS.NOTIFICATION_ID,
                        SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID,
                        SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND,
                        SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.STATUS,
                        SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.CREATED_AT,
                        SENT_NOTIFICATIONS.UPDATED_AT
                )
                .select(dsl.select(
                        SENT_NOTIFICATIONS.NOTIFICATION_ID,
                        SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID,
                        SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND,
                        SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.STATUS,
                        SENT_NOTIFICATIONS.ATTEMPT.add(1),
                        SENT_NOTIFICATIONS.CREATED_AT,
                        SENT_NOTIFICATIONS.UPDATED_AT
                ).from(SENT_NOTIFICATIONS).where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId)))
                .onConflict(SENT_NOTIFICATIONS.NOTIFICATION_ID)
                .doUpdate()
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.RETRY_SCHEDULED.name())
                .set(SENT_NOTIFICATIONS.ATTEMPT, SENT_NOTIFICATIONS.ATTEMPT.add(1))
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .execute();
    }

    public void markFailedPermanent(String notificationId) {
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.FAILED_PERMANENT.name())
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    public boolean existsAndActiveSubscription(String notificationId) {
        return dsl.fetchExists(
                dsl.selectOne()
                        .from(SENT_NOTIFICATIONS)
                        .join(SUBSCRIPTIONS)
                        .on(SENT_NOTIFICATIONS.SUBSCRIPTION_ID.eq(SUBSCRIPTIONS.ID))
                        .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                        .and(SUBSCRIPTIONS.ACTIVE.isTrue())
        );
    }
}