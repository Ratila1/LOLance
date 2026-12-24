package io.lolance.notification.matching;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.dispatch.NotificationPublisher;
import io.lolance.notification.dispatch.SentNotificationRepository;
import io.lolance.notification.domain.NewsEvent;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.Subscription;
import io.lolance.notification.domain.SubscriptionType;
import io.lolance.notification.domain.TradeEvent;
import io.lolance.notification.observability.LogMasker;
import io.lolance.notification.observability.NotificationMetrics;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.stream.Stream;

import static io.lolance.notification.db.Tables.NOTIFICATION_LOG;
import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@Service
public class SubscriptionMatchingServiceImpl implements SubscriptionMatchingService {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionMatchingServiceImpl.class);
    private static final Duration DEFAULT_MARKET_PRICE_COOLDOWN = Duration.ofMinutes(5);

    private final DSLContext dsl;
    private final SentNotificationRepository sentRepo;
    private final NotificationPublisher publisher;
    private final TransactionTemplate transactionTemplate;
    private final LogMasker logMasker;
    private final NotificationProperties props;
    private final NotificationMetrics metrics;

    public SubscriptionMatchingServiceImpl(DSLContext dsl,
                                           SentNotificationRepository sentRepo,
                                           NotificationPublisher publisher,
                                           TransactionTemplate transactionTemplate,
                                           LogMasker logMasker,
                                           NotificationProperties props,
                                           NotificationMetrics metrics) {
        this.dsl = dsl;
        this.sentRepo = sentRepo;
        this.publisher = publisher;
        this.transactionTemplate = transactionTemplate;
        this.logMasker = logMasker;
        this.props = props;
        this.metrics = metrics;
    }

    @Override
    public void onTrade(TradeEvent event, OptionalLong prevPrice) {
        List<SendNotification> toPublish = transactionTemplate.execute(status -> matchTradeInTx(event, prevPrice));
        publishAll(toPublish);
    }

    @Override
    public List<SendNotification> matchTradeInTx(TradeEvent event, OptionalLong prevPrice) {
        var participantIds = Stream.of(event.buyerId(), event.sellerId())
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Condition tradeCondition = SUBSCRIPTIONS.TYPE.in(
                        SubscriptionType.PRICE_ABOVE.name(),
                        SubscriptionType.PRICE_BELOW.name())
                .and(SUBSCRIPTIONS.TICKER.eq(event.ticker()));
        if (!participantIds.isEmpty()) {
            tradeCondition = tradeCondition.or(
                    SUBSCRIPTIONS.TYPE.eq(SubscriptionType.MY_TRADES.name())
                            .and(SUBSCRIPTIONS.PLAYER_ID.in(participantIds))
                            .and(SUBSCRIPTIONS.TICKER.isNull().or(SUBSCRIPTIONS.TICKER.eq(event.ticker())))
            );
        }

        var rows = dsl.select(
                        SUBSCRIPTIONS.ID,
                        SUBSCRIPTIONS.PLAYER_ID,
                        SUBSCRIPTIONS.TYPE,
                        SUBSCRIPTIONS.TICKER,
                        SUBSCRIPTIONS.THRESHOLD_MINOR,
                        SUBSCRIPTIONS.ONE_SHOT,
                        SUBSCRIPTIONS.ACTIVE,
                        TELEGRAM_LINKS.CHAT_ID
                )
                .from(SUBSCRIPTIONS)
                .join(TELEGRAM_LINKS).on(SUBSCRIPTIONS.PLAYER_ID.eq(TELEGRAM_LINKS.PLAYER_ID))
                .where(SUBSCRIPTIONS.ACTIVE.isTrue())
                .and(tradeCondition)
                .fetch();

        List<SendNotification> toPublish = new ArrayList<>();
        for (var row : rows) {
            var subscription = new Subscription(
                    row.get(SUBSCRIPTIONS.ID),
                    row.get(SUBSCRIPTIONS.PLAYER_ID),
                    SubscriptionType.valueOf(row.get(SUBSCRIPTIONS.TYPE)),
                    row.get(SUBSCRIPTIONS.TICKER),
                    row.get(SUBSCRIPTIONS.THRESHOLD_MINOR),
                    row.get(SUBSCRIPTIONS.ONE_SHOT),
                    row.get(SUBSCRIPTIONS.ACTIVE)
            );
            long chatId = row.get(TELEGRAM_LINKS.CHAT_ID);

            var matchResult = SubscriptionMatcher.evaluateTrade(subscription, event, prevPrice);
            if (matchResult.isEmpty()) continue;

            String notificationId = NotificationIdFactory.of(subscription.id(), event.tradeId().toString());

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

            NotificationKind kind = switch (subscription.type()) {
                case PRICE_ABOVE, PRICE_BELOW -> NotificationKind.PRICE_ALERT;
                case MY_TRADES -> NotificationKind.MY_TRADE;
                default -> throw new IllegalStateException("Unexpected type for trade: " + subscription.type());
            };

            var sendNotification = new SendNotification(
                    notificationId,
                    subscription.id(),
                    subscription.playerId(),
                    chatId,
                    kind,
                    matchResult.get().text(),
                    Instant.now(),
                    0
            );

            sentRepo.insertPendingIfAbsent(sendNotification);
            toPublish.add(sendNotification);
        }
        return toPublish;
    }

    @Override
    public void onNews(NewsEvent event) {
        List<SendNotification> toPublish = transactionTemplate.execute(status -> matchNewsInTx(event));
        publishAll(toPublish);
    }

    @Override
    public List<SendNotification> matchNewsInTx(NewsEvent event) {
        var rows = dsl.select(
                        SUBSCRIPTIONS.ID,
                        SUBSCRIPTIONS.PLAYER_ID,
                        SUBSCRIPTIONS.TICKER,
                        TELEGRAM_LINKS.CHAT_ID
                )
                .from(SUBSCRIPTIONS)
                .join(TELEGRAM_LINKS).on(SUBSCRIPTIONS.PLAYER_ID.eq(TELEGRAM_LINKS.PLAYER_ID))
                .where(SUBSCRIPTIONS.ACTIVE.isTrue())
                .and(SUBSCRIPTIONS.TYPE.eq(SubscriptionType.NEWS.name()))
                .and(
                        event.ticker() != null
                                ? SUBSCRIPTIONS.TICKER.isNull().or(SUBSCRIPTIONS.TICKER.eq(event.ticker()))
                                : SUBSCRIPTIONS.TICKER.isNull()
                )
                .fetch();

        List<SendNotification> toPublish = new ArrayList<>();
        for (var row : rows) {
            var subscription = new Subscription(
                    row.get(SUBSCRIPTIONS.ID),
                    row.get(SUBSCRIPTIONS.PLAYER_ID),
                    SubscriptionType.NEWS,
                    row.get(SUBSCRIPTIONS.TICKER),
                    null,
                    false,
                    true
            );
            long chatId = row.get(TELEGRAM_LINKS.CHAT_ID);

            var matchResult = SubscriptionMatcher.evaluateNews(subscription, event);
            if (matchResult.isEmpty()) continue;

            String notificationId = NotificationIdFactory.of(subscription.id(), event.newsId().toString());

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

            var sendNotification = new SendNotification(
                    notificationId,
                    subscription.id(),
                    subscription.playerId(),
                    chatId,
                    NotificationKind.NEWS,
                    matchResult.get().text(),
                    Instant.now(),
                    0
            );

            sentRepo.insertPendingIfAbsent(sendNotification);
            toPublish.add(sendNotification);
        }
        return toPublish;
    }

    @Override
    public List<SendNotification> matchMarketPriceInTx(String ticker, long currentPriceMinor, OptionalLong prevPrice, Instant now) {
        if (prevPrice.isEmpty() || prevPrice.getAsLong() == currentPriceMinor) {
            return List.of();
        }

        var rows = dsl.select(
                        SUBSCRIPTIONS.ID,
                        SUBSCRIPTIONS.PLAYER_ID,
                        SUBSCRIPTIONS.TYPE,
                        SUBSCRIPTIONS.TICKER,
                        SUBSCRIPTIONS.THRESHOLD_MINOR,
                        SUBSCRIPTIONS.ONE_SHOT,
                        SUBSCRIPTIONS.ACTIVE,
                        SUBSCRIPTIONS.LAST_TRIGGERED_AT,
                        TELEGRAM_LINKS.CHAT_ID
                )
                .from(SUBSCRIPTIONS)
                .join(TELEGRAM_LINKS).on(SUBSCRIPTIONS.PLAYER_ID.eq(TELEGRAM_LINKS.PLAYER_ID))
                .where(SUBSCRIPTIONS.ACTIVE.isTrue())
                .and(SUBSCRIPTIONS.TYPE.in(
                        SubscriptionType.MARKET_PRICE_ABOVE.name(),
                        SubscriptionType.MARKET_PRICE_BELOW.name()))
                .and(SUBSCRIPTIONS.TICKER.eq(ticker))
                .forUpdate()
                .of(SUBSCRIPTIONS)
                .fetch();

        Duration cooldown = resolveMarketPriceCooldown();
        List<SendNotification> toPublish = new ArrayList<>();
        for (var row : rows) {
            var subscription = new Subscription(
                    row.get(SUBSCRIPTIONS.ID),
                    row.get(SUBSCRIPTIONS.PLAYER_ID),
                    SubscriptionType.valueOf(row.get(SUBSCRIPTIONS.TYPE)),
                    row.get(SUBSCRIPTIONS.TICKER),
                    row.get(SUBSCRIPTIONS.THRESHOLD_MINOR),
                    row.get(SUBSCRIPTIONS.ONE_SHOT),
                    row.get(SUBSCRIPTIONS.ACTIVE),
                    row.get(SUBSCRIPTIONS.LAST_TRIGGERED_AT)
            );
            long chatId = row.get(TELEGRAM_LINKS.CHAT_ID);

            var matchResult = SubscriptionMatcher.evaluateMarketPrice(subscription, ticker, currentPriceMinor, prevPrice);
            if (matchResult.isEmpty()) continue;

            if (!subscription.oneShot()
                    && subscription.lastTriggeredAt() != null
                    && subscription.lastTriggeredAt().plus(cooldown).isAfter(now)) {
                metrics.incrementMarketPriceCooldownSkipped();
                log.debug("Market price alert cooldown active: subscription={}, ticker={}", subscription.id(), ticker);
                continue;
            }

            if (subscription.oneShot()) {
                dsl.update(SUBSCRIPTIONS)
                        .set(SUBSCRIPTIONS.ACTIVE, false)
                        .set(SUBSCRIPTIONS.LAST_TRIGGERED_AT, now)
                        .set(SUBSCRIPTIONS.UPDATED_AT, now)
                        .where(SUBSCRIPTIONS.ID.eq(subscription.id()))
                        .execute();
            } else {
                dsl.update(SUBSCRIPTIONS)
                        .set(SUBSCRIPTIONS.LAST_TRIGGERED_AT, now)
                        .set(SUBSCRIPTIONS.UPDATED_AT, now)
                        .where(SUBSCRIPTIONS.ID.eq(subscription.id()))
                        .execute();
            }

            String notificationId = NotificationIdFactory.ofMarketPrice(subscription.id(), now, currentPriceMinor);
            var sendNotification = new SendNotification(
                    notificationId,
                    subscription.id(),
                    subscription.playerId(),
                    chatId,
                    NotificationKind.MARKET_PRICE_ALERT,
                    matchResult.get().text(),
                    now,
                    0
            );

            sentRepo.insertPendingIfAbsent(sendNotification);
            toPublish.add(sendNotification);
        }
        return toPublish;
    }

    private Duration resolveMarketPriceCooldown() {
        if (props != null && props.marketPrice() != null
                && props.marketPrice().cooldown() != null
                && !props.marketPrice().cooldown().isNegative()) {
            return props.marketPrice().cooldown();
        }
        return DEFAULT_MARKET_PRICE_COOLDOWN;
    }

    @Override
    public void publishAll(List<SendNotification> notifications) {
        if (notifications == null || notifications.isEmpty()) {
            return;
        }
        for (var notification : notifications) {
            try {
                publisher.publish(notification);
            } catch (Exception ex) {
                log.warn("Failed to publish notification {} to RabbitMQ (left PENDING for sweeper): {}",
                        notification.notificationId(), logMasker.mask(ex.getMessage()));
            }
        }
    }
}
