package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.dispatch.NotificationPublisher;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.matching.NotificationIdFactory;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;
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
        return enqueue(digestDay, null, true);
    }

    @Transactional
    public int enqueueImmediate(String digestDay) {
        String runId = UUID.randomUUID().toString();
        return enqueue(digestDay, runId, false);
    }

    private int enqueue(String digestDay, String manualRunId, boolean delayed) {
        var subscriptions = dsl.select(SUBSCRIPTIONS.ID, SUBSCRIPTIONS.PLAYER_ID, TELEGRAM_LINKS.CHAT_ID)
                .from(SUBSCRIPTIONS)
                .join(TELEGRAM_LINKS).on(SUBSCRIPTIONS.PLAYER_ID.eq(TELEGRAM_LINKS.PLAYER_ID))
                .where(SUBSCRIPTIONS.ACTIVE.isTrue())
                .and(SUBSCRIPTIONS.TYPE.eq(NotificationKind.DAILY_DIGEST.name()))
                .fetch();

        int count = 0;
        for (var sub : subscriptions) {
            UUID subscriptionId = sub.value1();
            UUID playerId = sub.value2();
            long chatId = sub.value3();

            String notificationId = manualRunId == null
                    ? NotificationIdFactory.ofDigest(subscriptionId, digestDay, null)
                    : NotificationIdFactory.ofDigest(subscriptionId, digestDay, manualRunId);

            Instant now = Instant.now();
            int inserted = dsl.insertInto(SENT_NOTIFICATIONS)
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
                            notificationId, subscriptionId, playerId, chatId,
                            NotificationKind.DAILY_DIGEST.name(), null,
                            SentNotificationStatus.PENDING.name(), 0,
                            now, now
                    )
                    .onConflict(SENT_NOTIFICATIONS.NOTIFICATION_ID)
                    .doNothing()
                    .execute();
            if (inserted == 0) {
                continue;
            }

            var notification = new SendNotification(
                    notificationId, subscriptionId, playerId, chatId,
                    NotificationKind.DAILY_DIGEST, null, Instant.now(), 0
            );

            if (delayed) {
                long expirationMs = clock.expirationTo(props.digest().deliveryTime());
                publisher.publish(notification, expirationMs);
            } else {
                publisher.publish(notification);
            }
            count++;
        }

        return count;
    }
}
