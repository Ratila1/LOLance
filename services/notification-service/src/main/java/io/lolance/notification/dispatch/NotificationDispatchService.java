package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.digest.DigestContentBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

@Component
public class NotificationDispatchService {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatchService.class);
    private static final Duration STALE_THRESHOLD = Duration.ofSeconds(60);

    private final SentNotificationRepository repository;
    private final ChatRateLimiter rateLimiter;
    private final NotificationSender sender;
    private final RetryRouter retryRouter;
    private final DlqRouter dlqRouter;
    private final DigestContentBuilder digestBuilder;
    private final NotificationProperties props;

    public NotificationDispatchService(SentNotificationRepository repository,
                                       ChatRateLimiter rateLimiter,
                                       NotificationSender sender,
                                       RetryRouter retryRouter,
                                       DlqRouter dlqRouter,
                                       DigestContentBuilder digestBuilder,
                                       NotificationProperties props) {
        this.repository = repository;
        this.rateLimiter = rateLimiter;
        this.sender = sender;
        this.retryRouter = retryRouter;
        this.dlqRouter = dlqRouter;
        this.digestBuilder = digestBuilder;
        this.props = props;
    }

    @RabbitListener(queues = "${notification.bus.send-queue}")
    public void handle(@Payload SendNotification notification,
                       @Header(name = "x-attempt", required = false, defaultValue = "0") int attempt) {
        // 1. Fast path: check status - skip if already SENT or FAILED_PERMANENT or fresh SENDING
        var statusOpt = repository.statusOf(notification.notificationId());
        if (statusOpt.isPresent()) {
            var status = statusOpt.get();
            if (status == SentNotificationStatus.SENT || status == SentNotificationStatus.FAILED_PERMANENT) {
                log.debug("Notification {} already in terminal state: {}", notification.notificationId(), status);
                return; // ack handled by container
            }
            if (status == SentNotificationStatus.SENDING) {
                // Check if stale (> 60s)
                // This is done in acquireStale below
            }
        }

        // 2. For DAILY_DIGEST, verify telegram_links still exists
        if (notification.kind() == io.lolance.notification.domain.NotificationKind.DAILY_DIGEST) {
            if (!repository.existsAndActiveSubscription(notification.notificationId())) {
                log.debug("Digest notification {} has no active subscription/link, skipping", notification.notificationId());
                return;
            }
        }

        // 3. Build digest text if needed (for DAILY_DIGEST with null text)
        String text = notification.text();
        if (notification.kind() == io.lolance.notification.domain.NotificationKind.DAILY_DIGEST && text == null) {
            text = digestBuilder.build(notification);
        }

        // 4. Rate limiting
        if (props.rateLimit().enabled()) {
            rateLimiter.acquire(notification.chatId());
        }

        // 5. Atomic capture of SENDING state
        boolean acquired = false;
        if (attempt == 0) {
            // First attempt - try PENDING -> SENDING
            acquired = repository.acquireSending(notification.notificationId());
        } else {
            // Retry attempt - try RETRY_SCHEDULED -> SENDING
            acquired = repository.acquireRetryScheduled(notification.notificationId());
            if (!acquired) {
                // Maybe stale SENDING from previous attempt
                acquired = repository.acquireStale(notification.notificationId(), STALE_THRESHOLD);
            }
        }

        if (!acquired) {
            // Could not acquire - maybe fresh SENDING (< 60s) or already processed
            var currentStatus = repository.statusOf(notification.notificationId());
            if (currentStatus.isPresent() && currentStatus.get() == SentNotificationStatus.SENDING) {
                // Check if stale
                acquired = repository.acquireStale(notification.notificationId(), STALE_THRESHOLD);
            }
            if (!acquired) {
                log.debug("Could not acquire SENDING for {}, skipping", notification.notificationId());
                return;
            }
        }

        // 6. Send via Telegram or log
        var outcome = sender.send(new SendNotification(
                notification.notificationId(),
                notification.subscriptionId(),
                notification.playerId(),
                notification.chatId(),
                notification.kind(),
                text,
                notification.createdAt(),
                attempt
        ));

        // 7. Handle outcome
        switch (outcome) {
            case NotificationSender.SendOutcome.Delivered delivered -> {
                repository.markSent(notification.notificationId(), delivered.messageId());
                log.debug("Notification {} delivered, messageId={}", notification.notificationId(), delivered.messageId());
            }
            case NotificationSender.SendOutcome.RateLimited rateLimited -> {
                var retryAfter = rateLimited.retryAfterSeconds();
                var queue = retryRouter.route(notification, attempt, retryAfter);
                retryRouter.publishToRetry(notification, attempt, queue, retryAfter);
                log.debug("Notification {} rate limited, retry after {}s -> {}", notification.notificationId(), retryAfter, queue);
            }
            case NotificationSender.SendOutcome.TemporaryFailure temporaryFailure -> {
                var queue = retryRouter.routeForAttempt(attempt + 1);
                retryRouter.publishToRetry(notification, attempt, queue, 0);
                log.warn("Notification {} temporary failure: {}", notification.notificationId(), temporaryFailure.cause().getMessage());
            }
            case NotificationSender.SendOutcome.PermanentlyFailed permanentlyFailed -> {
                repository.markFailedPermanent(notification.notificationId());
                log.warn("Notification {} permanently failed: {}", notification.notificationId(), permanentlyFailed.reason());
            }
        }
    }
}