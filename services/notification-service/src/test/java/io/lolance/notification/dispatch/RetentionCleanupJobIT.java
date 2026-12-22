package io.lolance.notification.dispatch;

import io.lolance.notification.support.PostgresContainerBase;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static io.lolance.notification.db.Tables.LINK_CODES;
import static io.lolance.notification.db.Tables.NOTIFICATION_LOG;
import static io.lolance.notification.db.Tables.PROCESSED_TRADE_STATS;
import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class RetentionCleanupJobIT extends PostgresContainerBase {

    @Autowired
    DSLContext dsl;

    @Autowired
    RetentionCleanupJob retentionCleanupJob;

    @Test
    void deletesExpiredAndOldTerminalRowsWhilePreservingRecentAndDlqRows() {
        Instant now = Instant.now();
        Instant old = now.minus(45, ChronoUnit.DAYS);

        String expiredCode = "EXP" + UUID.randomUUID().toString().substring(0, 5).toUpperCase();
        String activeCode = "ACT" + UUID.randomUUID().toString().substring(0, 5).toUpperCase();
        dsl.insertInto(LINK_CODES)
                .columns(LINK_CODES.CODE, LINK_CODES.PLAYER_ID, LINK_CODES.EXPIRES_AT)
                .values(expiredCode, UUID.randomUUID(), now.minus(1, ChronoUnit.HOURS))
                .values(activeCode, UUID.randomUUID(), now.plus(1, ChronoUnit.HOURS))
                .execute();

        UUID oldSubId = UUID.randomUUID();
        UUID oldEventId = UUID.randomUUID();
        UUID recentSubId = UUID.randomUUID();
        UUID recentEventId = UUID.randomUUID();
        dsl.insertInto(NOTIFICATION_LOG)
                .columns(NOTIFICATION_LOG.SUBSCRIPTION_ID, NOTIFICATION_LOG.EVENT_ID, NOTIFICATION_LOG.CREATED_AT)
                .values(oldSubId, oldEventId, old)
                .values(recentSubId, recentEventId, now)
                .execute();

        UUID oldTradeEventId = UUID.randomUUID();
        UUID recentTradeEventId = UUID.randomUUID();
        dsl.insertInto(PROCESSED_TRADE_STATS)
                .columns(PROCESSED_TRADE_STATS.EVENT_ID, PROCESSED_TRADE_STATS.PROCESSED_AT)
                .values(oldTradeEventId, old)
                .values(recentTradeEventId, now)
                .execute();

        String oldSentId = "ret-sent-" + UUID.randomUUID();
        String oldDlqId = "ret-dlq-" + UUID.randomUUID();
        String recentSentId = "ret-recent-" + UUID.randomUUID();
        dsl.insertInto(SENT_NOTIFICATIONS)
                .columns(SENT_NOTIFICATIONS.NOTIFICATION_ID, SENT_NOTIFICATIONS.SUBSCRIPTION_ID,
                        SENT_NOTIFICATIONS.PLAYER_ID, SENT_NOTIFICATIONS.CHAT_ID,
                        SENT_NOTIFICATIONS.KIND, SENT_NOTIFICATIONS.STATUS,
                        SENT_NOTIFICATIONS.IN_DLQ, SENT_NOTIFICATIONS.CREATED_AT, SENT_NOTIFICATIONS.UPDATED_AT)
                .values(oldSentId, UUID.randomUUID(), UUID.randomUUID(), 1L, "PRICE_ALERT", "SENT", false, old, old)
                .values(oldDlqId, UUID.randomUUID(), UUID.randomUUID(), 1L, "PRICE_ALERT", "FAILED_PERMANENT", true, old, old)
                .values(recentSentId, UUID.randomUUID(), UUID.randomUUID(), 1L, "PRICE_ALERT", "SENT", false, now, now)
                .execute();

        var stats = retentionCleanupJob.cleanup();
        assertThat(stats.linkCodes()).isGreaterThanOrEqualTo(1);
        assertThat(stats.notificationLog()).isGreaterThanOrEqualTo(1);
        assertThat(stats.processedTradeStats()).isGreaterThanOrEqualTo(1);
        assertThat(stats.sentNotifications()).isGreaterThanOrEqualTo(1);

        assertThat(dsl.fetchCount(LINK_CODES, LINK_CODES.CODE.eq(expiredCode))).isZero();
        assertThat(dsl.fetchCount(LINK_CODES, LINK_CODES.CODE.eq(activeCode))).isEqualTo(1);

        assertThat(dsl.fetchCount(NOTIFICATION_LOG, NOTIFICATION_LOG.EVENT_ID.eq(oldEventId))).isZero();
        assertThat(dsl.fetchCount(NOTIFICATION_LOG, NOTIFICATION_LOG.EVENT_ID.eq(recentEventId))).isEqualTo(1);

        assertThat(dsl.fetchCount(PROCESSED_TRADE_STATS, PROCESSED_TRADE_STATS.EVENT_ID.eq(oldTradeEventId))).isZero();
        assertThat(dsl.fetchCount(PROCESSED_TRADE_STATS, PROCESSED_TRADE_STATS.EVENT_ID.eq(recentTradeEventId))).isEqualTo(1);

        assertThat(dsl.fetchCount(SENT_NOTIFICATIONS, SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(oldSentId))).isZero();
        assertThat(dsl.fetchCount(SENT_NOTIFICATIONS, SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(oldDlqId))).isEqualTo(1);
        assertThat(dsl.fetchCount(SENT_NOTIFICATIONS, SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(recentSentId))).isEqualTo(1);
    }
}
