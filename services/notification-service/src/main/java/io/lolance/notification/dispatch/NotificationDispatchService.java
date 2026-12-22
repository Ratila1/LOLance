package io.lolance.notification.dispatch;

import com.rabbitmq.client.Channel;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.digest.DigestContentBuilder;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.observability.LogMasker;
import io.lolance.notification.observability.MdcFilter;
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
import java.util.List;
import java.util.Map;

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
    private final LogMasker logMasker;

    public NotificationDispatchService(SentNotificationRepository repository,
                                       ChatRateLimiter rateLimiter,
                                       NotificationSender sender,
                                       RetryRouter retryRouter,
                                       DlqRouter dlqRouter,
                                       DigestContentBuilder digestBuilder,
                                       NotificationProperties props,
                                       NotificationMetrics metrics,
                                       LogMasker logMasker) {
        this.repository = repository;
        this.rateLimiter = rateLimiter;
        this.sender = sender;
        this.retryRouter = retryRouter;
        this.dlqRouter = dlqRouter;
        this.digestBuilder = digestBuilder;
        this.props = props;
        this.metrics = metrics;
        this.logMasker = logMasker;
    }

    @RabbitListener(queues = "${notification.bus.send-queue}")
    public void handle(@Payload SendNotification notification,
                       @Header(name = "x-attempt", required = false, defaultValue = "0") int attempt,
                       @Header(name = "x-death", required = false) List<Map<String, Object>> xDeath,
                       @Header(name = "traceparent", required = false) String traceparent,
                       Channel channel,
                       @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        int effectiveAttempt = Math.max(attempt, extractDeathCount(xDeath));
        MdcFilter.syncTraceMdc(traceparent);
        MDC.put("playerId", notification.playerId().toString());
        MDC.put("subscriptionId", notification.subscriptionId().toString());
        MDC.put("notificationId", notification.notificationId());
        try {
            process(notification, effectiveAttempt, traceparent);
            channel.basicAck(deliveryTag, false);
        } catch (Exception ex) {
            log.error("Unhandled error dispatching notification {} (attempt={}): {} [type={}, cause={}]",
                    notification.notificationId(),
                    effectiveAttempt,
                    logMasker.mask(ex.getMessage()),
                    ex.getClass().getSimpleName(),
                    ex.getCause() != null ? logMasker.mask(ex.getCause().getMessage()) : "none");
            try {
                handleUnhandledFailure(notification, effectiveAttempt, traceparent, ex);
                channel.basicAck(deliveryTag, false);
            } catch (Exception routingEx) {
                log.error("Failed to route unhandled notification {} to retry/DLQ: {} [type={}]",
                        notification.notificationId(),
                        logMasker.mask(routingEx.getMessage()),
                        routingEx.getClass().getSimpleName());
                channel.basicNack(deliveryTag, false, false);
            }
        } finally {
            MDC.remove("playerId");
            MDC.remove("subscriptionId");
            MDC.remove("notificationId");
            MdcFilter.clearTraceMdc();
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

        // 4. Build final payload with digest text before claiming SENDING so text and digest_day persist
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

        // 5. Rate limiting before claiming SENDING so queue wait does not expire the 60s lock
        if (props.rateLimit().enabled()) {
            rateLimiter.acquire(notification.chatId());
        }

        // 6. Atomic capture of SENDING state
        if (!repository.claimSending(payload, STALE_THRESHOLD)) {
            metrics.incrementDedupSkipped();
            log.debug("Could not acquire SENDING for {}, skipping", notification.notificationId());
            return;
        }

        // 7. Send via Telegram or log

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
                    repository.markFailedPermanent(payload, attempt, "Rate limited after " + attempt + " attempts", true);
                    dlqRouter.toDlq(payload, traceparent);
                    metrics.incrementSent(kindLabel, "permanently_failed");
                    log.warn("Notification {} exhausted {} attempts on 429, routed to DLQ", notification.notificationId(), attempt);
                } else {
                    String queue = retryRouter.route(payload, attempt, retryAfter);
                    repository.markRetryScheduled(payload, attempt + 1, "Rate limited (429), retry_after=" + retryAfter);
                    retryRouter.publishToRetry(payload, attempt, queue, retryAfter, traceparent);
                    metrics.incrementRetry();
                    log.debug("Notification {} rate limited, retry after {}s -> {}", notification.notificationId(), retryAfter, queue);
                }
            }
            case NotificationSender.SendOutcome.TemporaryFailure temporaryFailure ->
                    handleTemporaryFailure(payload, attempt, traceparent, temporaryFailure.cause());
            case NotificationSender.SendOutcome.PermanentlyFailed permanentlyFailed -> {
                repository.unlinkChatAndDeactivateSubscriptions(notification.playerId(), notification.chatId());
                repository.markFailedPermanent(
                        notification.notificationId(),
                        "Permanent Telegram error: " + permanentlyFailed.reason(),
                        false
                );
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
        String maskedError = cause != null ? logMasker.mask(cause.getMessage()) : "Temporary failure";
        if (attempt >= MAX_ATTEMPTS) {
            repository.markFailedPermanent(payload, attempt, maskedError, true);
            dlqRouter.toDlq(payload, traceparent);
            metrics.incrementSent(kindLabel, "permanently_failed");
            log.warn("Notification {} exhausted {} attempts, routed to DLQ: {}",
                    payload.notificationId(), attempt, maskedError);
        } else {
            String queue = retryRouter.routeForAttempt(attempt);
            repository.markRetryScheduled(payload, attempt + 1, maskedError);
            retryRouter.publishToRetry(payload, attempt, queue, 0, traceparent);
            metrics.incrementRetry();
            log.warn("Notification {} temporary failure (attempt {} -> {}): {}",
                    payload.notificationId(), attempt, queue, maskedError);
        }
    }

    private void handleUnhandledFailure(SendNotification notification, int attempt, String traceparent, Exception ex) {
        String kindLabel = notification.kind().name();
        String maskedError = logMasker.mask(ex.getMessage());
        if (attempt >= MAX_ATTEMPTS) {
            try {
                repository.markFailedPermanent(notification, attempt, maskedError, true);
            } catch (Exception dbEx) {
                log.warn("Could not persist FAILED_PERMANENT for {}: {}",
                        notification.notificationId(), logMasker.mask(dbEx.getMessage()));
            }
            dlqRouter.toDlq(notification, traceparent);
            metrics.incrementSent(kindLabel, "permanently_failed");
            log.warn("Notification {} exhausted {} attempts on unhandled error, routed to DLQ",
                    notification.notificationId(), attempt);
        } else {
            String queue = retryRouter.routeForAttempt(attempt);
            try {
                repository.markRetryScheduled(notification, attempt + 1, maskedError);
            } catch (Exception dbEx) {
                log.warn("Could not persist RETRY_SCHEDULED for {}: {}",
                        notification.notificationId(), logMasker.mask(dbEx.getMessage()));
            }
            retryRouter.publishToRetry(notification, attempt, queue, 0, traceparent);
            metrics.incrementRetry();
        }
    }

    private static int extractDeathCount(List<Map<String, Object>> xDeath) {
        if (xDeath == null || xDeath.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (var entry : xDeath) {
            Object count = entry.get("count");
            if (count instanceof Number n) {
                total += n.intValue();
            }
        }
        return total;
    }
}
