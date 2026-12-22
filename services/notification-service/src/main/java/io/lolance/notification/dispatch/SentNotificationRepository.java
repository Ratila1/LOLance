package io.lolance.notification.dispatch;

import io.lolance.notification.db.tables.records.SentNotificationsRecord;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;
import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@Repository
public class SentNotificationRepository {

    private static final int MAX_ERROR_LENGTH = 1000;

    private final DSLContext dsl;

    public SentNotificationRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public boolean insertPendingIfAbsent(SendNotification notification) {
        Instant now = Instant.now();
        int inserted = dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(
                        SENT_NOTIFICATIONS.NOTIFICATION_ID,
                        SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID,
                        SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND,
                        SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.DIGEST_DAY,
                        SENT_NOTIFICATIONS.STATUS,
                        SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.IN_DLQ,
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
                        notification.digestDay(),
                        SentNotificationStatus.PENDING.name(),
                        notification.attempt(),
                        false,
                        notification.createdAt() != null ? notification.createdAt() : now,
                        now
                )
                .onConflict(SENT_NOTIFICATIONS.NOTIFICATION_ID)
                .doNothing()
                .execute();
        return inserted == 1;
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
                        SENT_NOTIFICATIONS.DIGEST_DAY,
                        SENT_NOTIFICATIONS.STATUS,
                        SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.IN_DLQ,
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
                        notification.digestDay(),
                        SentNotificationStatus.SENDING.name(),
                        notification.attempt(),
                        false,
                        notification.createdAt() != null ? notification.createdAt() : now,
                        now
                )
                .onConflict(SENT_NOTIFICATIONS.NOTIFICATION_ID)
                .doUpdate()
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.SENDING.name())
                .set(SENT_NOTIFICATIONS.ATTEMPT, notification.attempt())
                .set(SENT_NOTIFICATIONS.TEXT, DSL.coalesce(DSL.val(notification.text()), SENT_NOTIFICATIONS.TEXT))
                .set(SENT_NOTIFICATIONS.DIGEST_DAY, DSL.coalesce(DSL.val(notification.digestDay()), SENT_NOTIFICATIONS.DIGEST_DAY))
                .set(SENT_NOTIFICATIONS.IN_DLQ, false)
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
        Instant now = Instant.now();
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.SENT.name())
                .set(SENT_NOTIFICATIONS.TELEGRAM_MESSAGE_ID, telegramMessageId)
                .set(SENT_NOTIFICATIONS.SENT_AT, now)
                .set(SENT_NOTIFICATIONS.IN_DLQ, false)
                .set(SENT_NOTIFICATIONS.ERROR, (String) null)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, now)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    @Transactional
    public void markRetryScheduled(SendNotification notification, int nextAttempt) {
        markRetryScheduled(notification, nextAttempt, null);
    }

    @Transactional
    public void markRetryScheduled(SendNotification notification, int nextAttempt, String error) {
        Instant now = Instant.now();
        String truncatedError = truncateError(error);
        dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(
                        SENT_NOTIFICATIONS.NOTIFICATION_ID,
                        SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID,
                        SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND,
                        SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.DIGEST_DAY,
                        SENT_NOTIFICATIONS.STATUS,
                        SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.ERROR,
                        SENT_NOTIFICATIONS.IN_DLQ,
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
                        notification.digestDay(),
                        SentNotificationStatus.RETRY_SCHEDULED.name(),
                        nextAttempt,
                        truncatedError,
                        false,
                        notification.createdAt() != null ? notification.createdAt() : now,
                        now
                )
                .onConflict(SENT_NOTIFICATIONS.NOTIFICATION_ID)
                .doUpdate()
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.RETRY_SCHEDULED.name())
                .set(SENT_NOTIFICATIONS.ATTEMPT, nextAttempt)
                .set(SENT_NOTIFICATIONS.TEXT, DSL.coalesce(DSL.val(notification.text()), SENT_NOTIFICATIONS.TEXT))
                .set(SENT_NOTIFICATIONS.DIGEST_DAY, DSL.coalesce(DSL.val(notification.digestDay()), SENT_NOTIFICATIONS.DIGEST_DAY))
                .set(SENT_NOTIFICATIONS.ERROR, truncatedError)
                .set(SENT_NOTIFICATIONS.IN_DLQ, false)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, now)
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
        markFailedPermanent(notificationId, null, false);
    }

    @Transactional
    public void markFailedPermanent(String notificationId, String error, boolean inDlq) {
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.FAILED_PERMANENT.name())
                .set(SENT_NOTIFICATIONS.ERROR, truncateError(error))
                .set(SENT_NOTIFICATIONS.IN_DLQ, inDlq)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, Instant.now())
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    @Transactional
    public void markFailedPermanent(SendNotification notification, int attempt, String error, boolean inDlq) {
        Instant now = Instant.now();
        String truncatedError = truncateError(error);
        dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(
                        SENT_NOTIFICATIONS.NOTIFICATION_ID,
                        SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID,
                        SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND,
                        SENT_NOTIFICATIONS.TEXT,
                        SENT_NOTIFICATIONS.DIGEST_DAY,
                        SENT_NOTIFICATIONS.STATUS,
                        SENT_NOTIFICATIONS.ATTEMPT,
                        SENT_NOTIFICATIONS.ERROR,
                        SENT_NOTIFICATIONS.IN_DLQ,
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
                        notification.digestDay(),
                        SentNotificationStatus.FAILED_PERMANENT.name(),
                        attempt,
                        truncatedError,
                        inDlq,
                        notification.createdAt() != null ? notification.createdAt() : now,
                        now
                )
                .onConflict(SENT_NOTIFICATIONS.NOTIFICATION_ID)
                .doUpdate()
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.FAILED_PERMANENT.name())
                .set(SENT_NOTIFICATIONS.ATTEMPT, attempt)
                .set(SENT_NOTIFICATIONS.TEXT, DSL.coalesce(DSL.val(notification.text()), SENT_NOTIFICATIONS.TEXT))
                .set(SENT_NOTIFICATIONS.DIGEST_DAY, DSL.coalesce(DSL.val(notification.digestDay()), SENT_NOTIFICATIONS.DIGEST_DAY))
                .set(SENT_NOTIFICATIONS.ERROR, truncatedError)
                .set(SENT_NOTIFICATIONS.IN_DLQ, inDlq)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, now)
                .execute();
    }

    public List<SentNotificationsRecord> findStaleForRecovery(Instant staleBefore, int limit) {
        return dsl.selectFrom(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.STATUS.eq(SentNotificationStatus.SENDING.name())
                        .and(SENT_NOTIFICATIONS.UPDATED_AT.lessThan(staleBefore)))
                .or(SENT_NOTIFICATIONS.STATUS.eq(SentNotificationStatus.PENDING.name())
                        .and(SENT_NOTIFICATIONS.KIND.ne("DAILY_DIGEST"))
                        .and(SENT_NOTIFICATIONS.UPDATED_AT.lessThan(staleBefore)))
                .orderBy(SENT_NOTIFICATIONS.UPDATED_AT.asc())
                .limit(limit)
                .forUpdate()
                .skipLocked()
                .fetch();
    }

    public void markRecoveredToRetry(String notificationId, int nextAttempt, String error, Instant now) {
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.RETRY_SCHEDULED.name())
                .set(SENT_NOTIFICATIONS.ATTEMPT, nextAttempt)
                .set(SENT_NOTIFICATIONS.ERROR, truncateError(error))
                .set(SENT_NOTIFICATIONS.IN_DLQ, false)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, now)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    public void markRecoveredToDlq(String notificationId, String error, Instant now) {
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.STATUS, SentNotificationStatus.FAILED_PERMANENT.name())
                .set(SENT_NOTIFICATIONS.ERROR, truncateError(error))
                .set(SENT_NOTIFICATIONS.IN_DLQ, true)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, now)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    public void touchPendingForRetry(String notificationId, Instant now) {
        dsl.update(SENT_NOTIFICATIONS)
                .set(SENT_NOTIFICATIONS.UPDATED_AT, now)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
    }

    private static String truncateError(String error) {
        if (error == null) {
            return null;
        }
        return error.length() > MAX_ERROR_LENGTH ? error.substring(0, MAX_ERROR_LENGTH) : error;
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
