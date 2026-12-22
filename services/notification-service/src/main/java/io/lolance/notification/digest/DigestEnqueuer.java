package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.dispatch.NotificationPublisher;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.matching.NotificationIdFactory;
import io.lolance.notification.observability.NotificationMetrics;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
    private final TransactionTemplate transactionTemplate;
    private final NotificationMetrics metrics;

    public DigestEnqueuer(DSLContext dsl,
                          NotificationPublisher publisher,
                          DigestClock clock,
                          NotificationProperties props,
                          TransactionTemplate transactionTemplate,
                          NotificationMetrics metrics) {
        this.dsl = dsl;
        this.publisher = publisher;
        this.clock = clock;
        this.props = props;
        this.transactionTemplate = transactionTemplate;
        this.metrics = metrics;
    }

    public int enqueueScheduled(String digestDay) {
        return enqueue(digestDay, null, true);
    }

    public int enqueueImmediate(String digestDay) {
        String runId = UUID.randomUUID().toString();
        return enqueue(digestDay, runId, false);
    }

    private int enqueue(String digestDay, String manualRunId, boolean delayed) {
        // Persist PENDING rows and commit BEFORE publishing to RabbitMQ so immediate consumers see the row.
        List<SendNotification> toPublish = transactionTemplate.execute(status -> {
            var subscriptions = dsl.select(SUBSCRIPTIONS.ID, SUBSCRIPTIONS.PLAYER_ID, TELEGRAM_LINKS.CHAT_ID)
                    .from(SUBSCRIPTIONS)
                    .join(TELEGRAM_LINKS).on(SUBSCRIPTIONS.PLAYER_ID.eq(TELEGRAM_LINKS.PLAYER_ID))
                    .where(SUBSCRIPTIONS.ACTIVE.isTrue())
                    .and(SUBSCRIPTIONS.TYPE.eq(NotificationKind.DAILY_DIGEST.name()))
                    .fetch();

            List<SendNotification> list = new ArrayList<>(subscriptions.size());
            for (var sub : subscriptions) {
                UUID subscriptionId = sub.value1();
                UUID playerId = sub.value2();
                long chatId = sub.value3();

                String notificationId = NotificationIdFactory.ofDigest(subscriptionId, digestDay, manualRunId);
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
                                notificationId, subscriptionId, playerId, chatId,
                                NotificationKind.DAILY_DIGEST.name(), null, digestDay,
                                SentNotificationStatus.PENDING.name(), 0, false,
                                now, now
                        )
                        .onConflict(SENT_NOTIFICATIONS.NOTIFICATION_ID)
                        .doNothing()
                        .execute();
                if (inserted == 0) {
                    continue;
                }

                list.add(new SendNotification(
                        notificationId, subscriptionId, playerId, chatId,
                        NotificationKind.DAILY_DIGEST, null, digestDay, now, 0
                ));
            }
            return list;
        });

        if (toPublish == null || toPublish.isEmpty()) {
            return 0;
        }

        for (var notification : toPublish) {
            if (delayed) {
                long expirationMs = clock.expirationTo(props.digest().deliveryTime());
                publisher.publish(notification, expirationMs);
            } else {
                publisher.publish(notification);
            }
        }
        metrics.incrementDigestEnqueued(toPublish.size());
        return toPublish.size();
    }
}
