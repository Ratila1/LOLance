package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.dispatch.NotificationPublisher;
import io.lolance.notification.matching.NotificationIdFactory;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@Component
public class DigestEnqueuer {

    private final DSLContext dsl;
    private final NotificationPublisher publisher;
    private final DigestClock clock;
    private final NotificationProperties props;

    public DigestEnqueuer(DSLContext dsl, NotificationPublisher publisher, DigestClock clock, NotificationProperties props) {
        this.dsl = dsl;
        this.publisher = publisher;
        this.clock = clock;
        this.props = props;
    }

    @Transactional
    public int enqueueScheduled(String digestDay) {
        var subscriptions = dsl.selectFrom(SUBSCRIPTIONS)
                .join(TELEGRAM_LINKS).on(SUBSCRIPTIONS.PLAYER_ID.eq(TELEGRAM_LINKS.PLAYER_ID))
                .where(SUBSCRIPTIONS.ACTIVE.eq(true))
                .and(SUBSCRIPTIONS.TYPE.eq(NotificationKind.DAILY_DIGEST.name()))
                .fetch();

        int count = 0;
        for (var sub : subscriptions) {
            UUID subscriptionId = sub.get(SUBSCRIPTIONS.ID);
            UUID playerId = sub.get(SUBSCRIPTIONS.PLAYER_ID);
            long chatId = sub.get(TELEGRAM_LINKS.CHAT_ID);

            String notificationId = NotificationIdFactory.ofDigest(subscriptionId, digestDay, "scheduled");

            // Check if already exists (idempotency)
            var existing = dsl.fetchExists(
                    "SELECT 1 FROM sent_notifications WHERE notification_id = ?", notificationId);
            if (existing) {
                continue;
            }

            // Insert into sent_notifications with PENDING status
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
                            notificationId, subscriptionId, playerId, chatId,
                            NotificationKind.DAILY_DIGEST.name(), null, // text=null -> built at delivery time
                            "PENDING", 0,
                            Instant.now(), Instant.now()
                    )
                    .execute();

            // Publish to digest delay queue with per-message expiration
            long expirationMs = clock.expirationTo(props.digest().deliveryTime());
            var notification = new SendNotification(
                    notificationId, subscriptionId, playerId, chatId,
                    NotificationKind.DAILY_DIGEST, null, Instant.now(), 0
            );

            publisher.publish(notification, expirationMs);
            count++;
        }

        return count;
    }
}