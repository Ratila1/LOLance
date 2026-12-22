package io.lolance.notification.dispatch;

import io.lolance.notification.domain.SentNotificationStatus;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static io.lolance.notification.db.Tables.LINK_CODES;
import static io.lolance.notification.db.Tables.NOTIFICATION_LOG;
import static io.lolance.notification.db.Tables.PROCESSED_TRADE_STATS;
import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;

/**
 * Periodically purges expired {@code link_codes} and aged terminal records from
 * {@code notification_log}, {@code processed_trade_stats}, and {@code sent_notifications}.
 */
@Component
public class RetentionCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(RetentionCleanupJob.class);

    private final DSLContext dsl;
    private final boolean enabled;
    private final long retentionDays;

    public RetentionCleanupJob(
            DSLContext dsl,
            @Value("${notification.retention.enabled:true}") boolean enabled,
            @Value("${notification.retention.days:30}") long retentionDays) {
        this.dsl = dsl;
        this.enabled = enabled;
        this.retentionDays = Math.max(1, retentionDays);
    }

    @Scheduled(cron = "${notification.retention.cron:0 0 3 * * *}")
    @Transactional
    public CleanupStats cleanup() {
        if (!enabled) {
            return new CleanupStats(0, 0, 0, 0);
        }

        Instant now = Instant.now();
        Instant cutoff = now.minus(Duration.ofDays(retentionDays));

        int deletedLinkCodes = dsl.deleteFrom(LINK_CODES)
                .where(LINK_CODES.EXPIRES_AT.lessThan(now))
                .execute();

        int deletedNotificationLog = dsl.deleteFrom(NOTIFICATION_LOG)
                .where(NOTIFICATION_LOG.CREATED_AT.lessThan(cutoff))
                .execute();

        int deletedTradeStats = dsl.deleteFrom(PROCESSED_TRADE_STATS)
                .where(PROCESSED_TRADE_STATS.PROCESSED_AT.lessThan(cutoff))
                .execute();

        int deletedSent = dsl.deleteFrom(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.STATUS.in(
                        List.of(SentNotificationStatus.SENT.name(), SentNotificationStatus.FAILED_PERMANENT.name())))
                .and(SENT_NOTIFICATIONS.IN_DLQ.isFalse())
                .and(SENT_NOTIFICATIONS.UPDATED_AT.lessThan(cutoff))
                .execute();

        if (deletedLinkCodes + deletedNotificationLog + deletedTradeStats + deletedSent > 0) {
            log.info("Retention cleanup completed: linkCodes={}, notificationLog={}, tradeStats={}, sentNotifications={}",
                    deletedLinkCodes, deletedNotificationLog, deletedTradeStats, deletedSent);
        }

        return new CleanupStats(deletedLinkCodes, deletedNotificationLog, deletedTradeStats, deletedSent);
    }

    public record CleanupStats(int linkCodes, int notificationLog, int processedTradeStats, int sentNotifications) {}
}
