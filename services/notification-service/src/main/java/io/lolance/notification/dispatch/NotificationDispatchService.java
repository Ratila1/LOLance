package io.lolance.notification.dispatch;

import com.rabbitmq.client.Channel;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.digest.DigestContentBuilder;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.observability.LogMasker;
import io.lolance.notification.observability.NotificationMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;

@Component
public class NotificationDispatchService {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatchService.class);
    private static final Duration STALE_THRESHOLD = Duration.ofSeconds(60);
    private static final int MAX_ATTEMPTS = 5;

    private final SentNotificationRepository repository;
    private final ChatRateLimiter rateLimiter;
    private final NotificationSender sender;
    private final RetryRouter retryRouter;
    private final DlqRouter dlqRouter;
    private final DigestContentBuilder digestBuilder;
    private final NotificationProperties props;
    private final NotificationMetrics metrics;

    public NotificationDispatchService(SentNotificationRepository repository,
                                       ChatRateLimiter rateLimiter,
                                       NotificationSender sender,
                                       RetryRouter retryRouter,
                                       DlqRouter dlqRouter,
                                       DigestContentBuilder digestBuilder,
                                       NotificationProperties props,
                                       NotificationMetrics metrics) {
        this.repository = repository;
        this.rateLimiter = rateLimiter;
        this.sender = sender;
        this.retryRouter = retryRouter;
        this.dlqRouter = dlqRouter;
        this.digestBuilder = digestBuilder;
        this.props = props;
        this.metrics = metrics;
    }

    @RabbitListener(queues = "${notification.bus.send-queue}")
    public void handle(@Payload SendNotification notification,
                       @Header(name = "x-attempt", required = false, defaultValue = "0") int attempt,
                       @Header(name = "traceparent", required = false) String traceparent,
                       Channel channel,
                       @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        MDC.put("playerId", notification.playerId().toString());
        MDC.put("subscriptionId", notification.subscriptionId().toString());
        MDC.put("notificationId", notification.notificationId());
        try {
            process(notification, attempt, traceparent);
            channel.basicAck(deliveryTag, false);
        } catch (Exception ex) {
            log.error("Unhandled error dispatching notification {}: {}", notification.notificationId(), ex.getMessage(), ex);
            channel.basicNack(deliveryTag, false, false);
        } finally {
            MDC.remove("playerId");
            MDC.remove("subscriptionId");
            MDC.remove("notificationId");
        }
    }

    private void process(SendNotification notification, int attempt, String traceparent) {
        // 1. Fast path: skip already finalized notifications before rate limiting
        var statusOpt = repository.statusOf(notification.notificationId());
        if (statusOpt.isPresent()) {
            var status = statusOpt.get();
            if (status == SentNotificationStatus.SENT || status == SentNotificationStatus.FAILED_PERMANENT) {
                metrics.incrementDedupSkipped();
                log.debug("Notification {} already in terminal state: {}", notification.notificationId(), status);
                return;
            }
        }

        // 2. For DAILY_DIGEST, verify subscription and telegram_links still exist
        if (notification.kind() == NotificationKind.DAILY_DIGEST) {
            if (!repository.existsAndActiveSubscription(notification.notificationId())) {
                log.debug("Digest notification {} has no active subscription/link, skipping", notification.notificationId());
                return;
            }
        }

        // 3. Build digest text if needed (at delivery time)
        String text = notification.text();
        if (notification.kind() == NotificationKind.DAILY_DIGEST && text == null) {
            try {
                text = digestBuilder.build(notification);
            } catch (Exception ex) {
                handleTemporaryFailure(notification, attempt, traceparent, ex);
                return;
            }
        }

        // 4. Rate limiting before claiming SENDING so queue wait does not expire the 60s lock
        if (props.rateLimit().enabled()) {
            rateLimiter.acquire(notification.chatId());
        }

        // 5. Atomic capture of SENDING state
        if (!repository.claimSending(notification, STALE_THRESHOLD)) {
            metrics.incrementDedupSkipped();
            log.debug("Could not acquire SENDING for {}, skipping", notification.notificationId());
            return;
        }

        // 6. Send via Telegram or log
        var payload = new SendNotification(
                notification.notificationId(),
                notification.subscriptionId(),
                notification.playerId(),
                notification.chatId(),
                notification.kind(),
                text,
                notification.digestDay(),
                notification.createdAt(),
                attempt
        );

        long startNanos = System.nanoTime();
        var outcome = sender.send(payload);
        metrics.recordTelegramLatency(Duration.ofNanos(System.nanoTime() - startNanos));

        // 7. Handle outcome
        String kindLabel = notification.kind().name();
        switch (outcome) {
            case NotificationSender.SendOutcome.Delivered delivered -> {
                repository.markSent(notification.notificationId(), delivered.messageId());
                metrics.incrementSent(kindLabel, "sent");
                log.debug("Notification {} delivered, messageId={}", notification.notificationId(), delivered.messageId());
            }
            case NotificationSender.SendOutcome.RateLimited rateLimited -> {
                int retryAfter = rateLimited.retryAfterSeconds();
                if (attempt >= MAX_ATTEMPTS) {
                    repository.markFailedPermanent(notification.notificationId());
                    dlqRouter.toDlq(payload, traceparent);
                    metrics.incrementSent(kindLabel, "permanently_failed");
                    log.warn("Notification {} exhausted {} attempts on 429, routed to DLQ", notification.notificationId(), attempt);
                } else {
                    String queue = retryRouter.route(payload, attempt, retryAfter);
                    repository.markRetryScheduled(payload, attempt + 1);
                    retryRouter.publishToRetry(payload, attempt, queue, retryAfter, traceparent);
                    metrics.incrementRetry();
                    log.debug("Notification {} rate limited, retry after {}s -> {}", notification.notificationId(), retryAfter, queue);
                }
            }
            case NotificationSender.SendOutcome.TemporaryFailure temporaryFailure ->
                    handleTemporaryFailure(payload, attempt, traceparent, temporaryFailure.cause());
            case NotificationSender.SendOutcome.PermanentlyFailed permanentlyFailed -> {
                repository.unlinkChatAndDeactivateSubscriptions(notification.playerId(), notification.chatId());
                repository.markFailedPermanent(notification.notificationId());
                metrics.incrementSent(kindLabel, "permanently_failed");
                log.warn("Notification {} permanently failed ({}), unlinked chat={}",
                        notification.notificationId(),
                        permanentlyFailed.reason(),
                        LogMasker.maskChatId(notification.chatId()));
            }
        }
    }

    private void handleTemporaryFailure(SendNotification payload, int attempt, String traceparent, Throwable cause) {
        String kindLabel = payload.kind().name();
        if (attempt >= MAX_ATTEMPTS) {
            repository.markRetryScheduled(payload, attempt);
            repository.markFailedPermanent(payload.notificationId());
            dlqRouter.toDlq(payload, traceparent);
            metrics.incrementSent(kindLabel, "permanently_failed");
            log.warn("Notification {} exhausted {} attempts, routed to DLQ: {}",
                    payload.notificationId(), attempt, cause.getMessage());
        } else {
            String queue = retryRouter.routeForAttempt(attempt);
            repository.markRetryScheduled(payload, attempt + 1);
            retryRouter.publishToRetry(payload, attempt, queue, 0, traceparent);
            metrics.incrementRetry();
            log.warn("Notification {} temporary failure (attempt {} -> {}): {}",
                    payload.notificationId(), attempt, queue, cause.getMessage());
        }
    }
}
