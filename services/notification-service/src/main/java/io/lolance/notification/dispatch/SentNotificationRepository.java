package io.lolance.notification.dispatch;

import io.lolance.notification.db.tables.records.SentNotificationsRecord;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;
import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@Repository
public class SentNotificationRepository {

    private final DSLContext dsl;

    public SentNotificationRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional(readOnly = true)
    public Optional<SentNotificationStatus> statusOf(String notificationId) {
        return dsl.select(SENT_NOTIFICATIONS.STATUS)
                .from(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .fetchOptionalInto(SentNotificationStatus.class);
    }

    @Transactional(readOnly = true)
    public Optional<SentNotificationsRecord> findById(String notificationId) {
        return dsl.selectFrom(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .fetchOptional();
    }

    /**
     * Atomically claims SENDING for a notification, inserting the row if it does not exist yet
     * or transitioning from PENDING / RETRY_SCHEDULED / stale SENDING.
     */
    @Transactional
    public boolean claimSending(SendNotification notification, Duration staleThreshold) {
        Instant now = Instant.now();
        Instant threshold = now.minus(staleThreshold);
        int affected = dsl.insertInto(SENT_NOTIFICATIONS)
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
                .values(
                        notification.notificationId(),
                        notification.subscriptionId(),
                        notification.playerId(),
                        notification.chatId(),
                        notification.kind().name(),
                        notification.text(),
                        SentNotificationStatus.SENDING.name(),
                        notification.attempt(),
                        notification.createdAt() != null ? notification.createdAt() : now,
                        now
                )
                .onConflict(SENT_NOTIFICATIONS.NOTIFICATION_ID)
                .doUpdate()
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.SENDING.name())
                .set(SENT_NOTIFICATIONS.UPDATED_AT, now)
                .where(SENT_NOTIFICATIONS.STATUS.in(
                                SentNotificationStatus.PENDING.name(),
                                SentNotificationStatus.RETRY_SCHEDULED.name()
                        )
                        .or(SENT_NOTIFICATIONS.STATUS.eq(SentNotificationStatus.SENDING.name())
                                .and(SENT_NOTIFICATIONS.UPDATED_AT.lessThan(threshold))))
                .execute();
        return affected == 1;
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

    @Transactional
    public void markSent(String notificationId, long telegramMessageId) {
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.SENT.name())
                .set(SENT_NOTIFICATIONS.TELEGRAM_MESSAGE_ID, telegramMessageId)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    @Transactional
    public void markRetryScheduled(SendNotification notification, int nextAttempt) {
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
                .values(
                        notification.notificationId(),
                        notification.subscriptionId(),
                        notification.playerId(),
                        notification.chatId(),
                        notification.kind().name(),
                        notification.text(),
                        SentNotificationStatus.RETRY_SCHEDULED.name(),
                        nextAttempt,
                        notification.createdAt() != null ? notification.createdAt() : Instant.now(),
                        Instant.now()
                )
                .onConflict(SENT_NOTIFICATIONS.NOTIFICATION_ID)
                .doUpdate()
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.RETRY_SCHEDULED.name())
                .set(SENT_NOTIFICATIONS.ATTEMPT, nextAttempt)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .execute();
    }

    @Transactional
    public void markRetryScheduled(String notificationId) {
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.RETRY_SCHEDULED.name())
                .set(SENT_NOTIFICATIONS.ATTEMPT, SENT_NOTIFICATIONS.ATTEMPT.add(1))
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    @Transactional
    public void markFailedPermanent(String notificationId) {
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.FAILED_PERMANENT.name())
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    @Transactional
    public void unlinkChatAndDeactivateSubscriptions(UUID playerId, long chatId) {
        dsl.deleteFrom(TELEGRAM_LINKS)
                .where(TELEGRAM_LINKS.PLAYER_ID.eq(playerId).or(TELEGRAM_LINKS.CHAT_ID.eq(chatId)))
                .execute();
        dsl.update(SUBSCRIPTIONS)
                .set(SUBSCRIPTIONS.ACTIVE, false)
                .set(SUBSCRIPTIONS.UPDATED_AT, Instant.now())
                .where(SUBSCRIPTIONS.PLAYER_ID.eq(playerId).and(SUBSCRIPTIONS.ACTIVE.isTrue()))
                .execute();
    }

    @Transactional(readOnly = true)
    public boolean existsAndActiveSubscription(String notificationId) {
        return dsl.fetchExists(
                dsl.selectOne()
                        .from(SENT_NOTIFICATIONS)
                        .join(SUBSCRIPTIONS)
                        .on(SENT_NOTIFICATIONS.SUBSCRIPTION_ID.eq(SUBSCRIPTIONS.ID))
                        .join(TELEGRAM_LINKS)
                        .on(SUBSCRIPTIONS.PLAYER_ID.eq(TELEGRAM_LINKS.PLAYER_ID))
                        .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                        .and(SUBSCRIPTIONS.ACTIVE.isTrue())
        );
    }
}
