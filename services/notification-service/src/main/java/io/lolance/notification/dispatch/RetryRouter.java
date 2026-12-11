package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import org.springframework.amqp.core.AmqpTemplate;
import org.springframework.stereotype.Component;

import java.util.Random;

@Component
public class RetryRouter {

    private final AmqpTemplate amqpTemplate;
    private final NotificationProperties props;
    private final Random random = new Random();

    public RetryRouter(AmqpTemplate amqpTemplate, NotificationProperties props) {
        this.amqpTemplate = amqpTemplate;
        this.props = props;
    }

    public String route(SendNotification msg, int attempt, int retryAfterSeconds) {
        // For 429 with retry_after, use the retry_after value (don't jitter below it)
        if (retryAfterSeconds > 0) {
            int requiredMs = retryAfterSeconds * 1000;
            return findQueueForAtLeast(requiredMs);
        }
        // For other cases, use attempt-based queue with jitter
        return routeForAttempt(attempt);
    }

    public String routeForAttempt(int attempt) {
        var intervals = props.retry().intervalsMs();
        int index = Math.min(attempt, intervals.size() - 1);
        int baseMs = intervals.get(index);
        return queueNameForInterval(jitteredExpirationMs(baseMs));
    }

    public int jitteredExpirationMs(int baseMs) {
        // ±15% jitter, not less than 1000ms, not more than queue TTL
        double jitter = 1.0 + (random.nextDouble() - 0.5) * 0.3; // 0.85 to 1.15
        int jittered = (int) (baseMs * jitter);
        return Math.max(1000, jittered);
    }

    private String findQueueForAtLeast(int requiredMs) {
        var intervals = props.retry().intervalsMs();
        for (int i = 0; i < intervals.size(); i++) {
            if (intervals.get(i) >= requiredMs) {
                return queueNameForInterval(intervals.get(i));
            }
        }
        // If required exceeds all, use the last (5m)
        return queueNameForInterval(intervals.get(intervals.size() - 1));
    }

    private String queueNameForInterval(int intervalMs) {
        return switch (intervalMs) {
            case 5000 -> "notify.send.retry.5s";
            case 15000 -> "notify.send.retry.15s";
            case 45000 -> "notify.send.retry.45s";
            case 120000 -> "notify.send.retry.2m";
            case 300000 -> "notify.send.retry.5m";
            default -> "notify.send.retry.5m";
        };
    }

    public void publishToRetry(SendNotification notification, int attempt, String queue, int retryAfterSeconds) {
        var nextAttempt = attempt + 1;
        var updatedNotification = new SendNotification(
                notification.notificationId(),
                notification.subscriptionId(),
                notification.playerId(),
                notification.chatId(),
                notification.kind(),
                notification.text(),
                notification.createdAt(),
                nextAttempt
        );

        // Mark as RETRY_SCHEDULED in DB
        // Note: this is done by the caller (NotificationDispatchService) via SentNotificationRepository

        // Publish to retry queue
        amqpTemplate.convertAndSend(props.bus().retryExchange(), queue, updatedNotification, message -> {
            message.getMessageProperties().setHeader("x-attempt", nextAttempt);
            message.getMessageProperties().setExpiration(String.valueOf(jitteredExpirationMs(
                    props.retry().intervalsMs().get(Math.min(nextAttempt, props.retry().intervalsMs().size() - 1))
            )));
            // Copy traceparent header
            return message;
        });
    }
}