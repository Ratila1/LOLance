package io.lolance.notification.matching;

import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.*;
import io.lolance.notification.dispatch.NotificationPublisher;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;

import static io.lolance.notification.db.Tables.NOTIFICATION_LOG;
import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;

@Service
public class SubscriptionMatchingServiceImpl implements SubscriptionMatchingService {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionMatchingServiceImpl.class);

    private final DSLContext dsl;
    private final NotificationPublisher publisher;
    private final NotificationProperties props;

    public SubscriptionMatchingServiceImpl(DSLContext dsl, NotificationPublisher publisher, NotificationProperties props) {
        this.dsl = dsl;
        this.publisher = publisher;
        this.props = props;
    }

    @Override
    @Transactional
    public void onTrade(TradeEvent event, OptionalLong prevPrice) {
        var subscriptions = dsl.selectFrom(SUBSCRIPTIONS)
                .where(SUBSCRIPTIONS.ACTIVE.eq(true))
                .and(SUBSCRIPTIONS.TICKER.eq(event.ticker()))
                .and(SUBSCRIPTIONS.TYPE.in(
                        SubscriptionType.PRICE_ABOVE.name(),
                        SubscriptionType.PRICE_BELOW.name(),
                        SubscriptionType.PRICE_CHANGE.name(),
                        SubscriptionType.MY_TRADES.name()
                ))
                .fetch();

        for (var sub : subscriptions) {
            var subscription = new Subscription(
                    sub.getId(),
                    sub.getPlayerId(),
                    SubscriptionType.valueOf(sub.getType()),
                    sub.getTicker(),
                    sub.getThresholdMinor(),
                    sub.getOneShot(),
                    sub.getActive()
            );

            var matchResult = SubscriptionMatcher.evaluateTrade(subscription, event, prevPrice);
            if (matchResult.isEmpty()) continue;

            String notificationId = NotificationIdFactory.of(subscription.id(), event.eventId().toString());

            // Deduplication: insert into notification_log
            int inserted = dsl.insertInto(NOTIFICATION_LOG)
                    .columns(NOTIFICATION_LOG.SUBSCRIPTION_ID, NOTIFICATION_LOG.EVENT_ID)
                    .values(subscription.id(), event.eventId())
                    .onConflict(NOTIFICATION_LOG.SUBSCRIPTION_ID, NOTIFICATION_LOG.EVENT_ID)
                    .doNothing()
                    .execute();

            if (inserted == 0) {
                log.debug("Duplicate notification skipped: subscription={}, event={}", subscription.id(), event.eventId());
                continue;
            }

            // Handle oneShot
            if (subscription.oneShot()) {
                dsl.update(SUBSCRIPTIONS)
                        .set(SUBSCRIPTIONS.ACTIVE, false)
                        .set(SUBSCRIPTIONS.UPDATED_AT, Instant.now())
                        .where(SUBSCRIPTIONS.ID.eq(subscription.id()))
                        .execute();
            }

            // Determine notification kind
            NotificationKind kind = switch (subscription.type()) {
                case PRICE_ABOVE, PRICE_BELOW, PRICE_CHANGE -> NotificationKind.PRICE_ALERT;
                case MY_TRADES -> NotificationKind.MY_TRADE;
                default -> throw new IllegalStateException("Unexpected type for trade: " + subscription.type());
            };

            var sendNotification = new SendNotification(
                    notificationId,
                    subscription.id(),
                    subscription.playerId(),
                    getChatId(subscription.playerId()),
                    kind,
                    matchResult.get().text(),
                    Instant.now(),
                    0
            );

            publisher.publish(sendNotification);
        }
    }

    @Override
    @Transactional
    public void onNews(NewsEvent event) {
        var subscriptions = dsl.selectFrom(SUBSCRIPTIONS)
                .where(SUBSCRIPTIONS.ACTIVE.eq(true))
                .and(SUBSCRIPTIONS.TYPE.eq(SubscriptionType.NEWS.name()))
                .and(
                        SUBSCRIPTIONS.TICKER.isNull()
                                .or(SUBSCRIPTIONS.TICKER.eq(event.ticker()))
                )
                .fetch();

        for (var sub : subscriptions) {
            var subscription = new Subscription(
                    sub.getId(),
                    sub.getPlayerId(),
                    SubscriptionType.NEWS,
                    sub.getTicker(),
                    sub.getThresholdMinor(),
                    sub.getOneShot(),
                    sub.getActive()
            );

            var matchResult = SubscriptionMatcher.evaluateNews(subscription, event);
            if (matchResult.isEmpty()) continue;

            String notificationId = NotificationIdFactory.of(subscription.id(), event.eventId().toString());

            int inserted = dsl.insertInto(NOTIFICATION_LOG)
                    .columns(NOTIFICATION_LOG.SUBSCRIPTION_ID, NOTIFICATION_LOG.EVENT_ID)
                    .values(subscription.id(), event.eventId())
                    .onConflict(NOTIFICATION_LOG.SUBSCRIPTION_ID, NOTIFICATION_LOG.EVENT_ID)
                    .doNothing()
                    .execute();

            if (inserted == 0) {
                log.debug("Duplicate notification skipped: subscription={}, event={}", subscription.id(), event.eventId());
                continue;
            }

            if (subscription.oneShot()) {
                dsl.update(SUBSCRIPTIONS)
                        .set(SUBSCRIPTIONS.ACTIVE, false)
                        .set(SUBSCRIPTIONS.UPDATED_AT, Instant.now())
                        .where(SUBSCRIPTIONS.ID.eq(subscription.id()))
                        .execute();
            }

            var sendNotification = new SendNotification(
                    notificationId,
                    subscription.id(),
                    subscription.playerId(),
                    getChatId(subscription.playerId()),
                    NotificationKind.NEWS,
                    matchResult.get().text(),
                    Instant.now(),
                    0
            );

            publisher.publish(sendNotification);
        }
    }

    private long getChatId(UUID playerId) {
        var record = dsl.select(io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID)
                .from(io.lolance.notification.db.Tables.TELEGRAM_LINKS)
                .where(io.lolance.notification.db.Tables.TELEGRAM_LINKS.PLAYER_ID.eq(playerId))
                .fetchOne();
        return record != null ? record.get(io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID) : 0L;
    }
}