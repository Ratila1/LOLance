package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import org.springframework.amqp.core.AmqpTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

@Component
public class RetryRouter {

    private final AmqpTemplate amqpTemplate;
    private final NotificationProperties props;

    public RetryRouter(AmqpTemplate amqpTemplate, NotificationProperties props) {
        this.amqpTemplate = amqpTemplate;
        this.props = props;
    }

    public String route(SendNotification msg, int attempt, int retryAfterSeconds) {
        if (retryAfterSeconds > 0) {
            int requiredMs = retryAfterSeconds * 1000;
            return findQueueForAtLeast(requiredMs);
        }
        return routeForAttempt(attempt);
    }

    public String routeForAttempt(int attempt) {
        var intervals = props.retry().intervalsMs();
        int index = Math.min(Math.max(attempt, 0), intervals.size() - 1);
        return queueNameForInterval(intervals.get(index));
    }

    public int jitteredExpirationMs(int baseMs) {
        double jitter = 1.0 + (ThreadLocalRandom.current().nextDouble() - 0.5) * 0.3;
        int jittered = (int) (baseMs * jitter);
        return Math.max(1000, Math.min(baseMs, jittered));
    }

    private String findQueueForAtLeast(int requiredMs) {
        var intervals = props.retry().intervalsMs();
        for (int interval : intervals) {
            if (interval >= requiredMs) {
                return queueNameForInterval(interval);
            }
        }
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

    private String routingKeyForQueue(String queue) {
        return switch (queue) {
            case "notify.send.retry.5s" -> "retry.5s";
            case "notify.send.retry.15s" -> "retry.15s";
            case "notify.send.retry.45s" -> "retry.45s";
            case "notify.send.retry.2m" -> "retry.2m";
            case "notify.send.retry.5m" -> "retry.5m";
            default -> "retry.5m";
        };
    }

    private int ttlForQueue(String queue) {
        var intervals = props.retry().intervalsMs();
        return switch (queue) {
            case "notify.send.retry.5s" -> intervals.get(0);
            case "notify.send.retry.15s" -> intervals.get(1);
            case "notify.send.retry.45s" -> intervals.get(2);
            case "notify.send.retry.2m" -> intervals.get(3);
            default -> intervals.get(4);
        };
    }

    public void publishToRetry(SendNotification notification, int attempt, String queue, int retryAfterSeconds, String traceparent) {
        int nextAttempt = attempt + 1;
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

        int queueTtlMs = ttlForQueue(queue);
        int expirationMs = retryAfterSeconds > 0
                ? Math.min(queueTtlMs, Math.max(1000, retryAfterSeconds * 1000))
                : jitteredExpirationMs(queueTtlMs);

        amqpTemplate.convertAndSend(props.bus().retryExchange(), routingKeyForQueue(queue), updatedNotification, message -> {
            message.getMessageProperties().setHeader("x-attempt", nextAttempt);
            message.getMessageProperties().setExpiration(String.valueOf(expirationMs));
            if (traceparent != null && !traceparent.isBlank()) {
                message.getMessageProperties().setHeader("traceparent", traceparent);
            }
            return message;
        });
    }

    public void publishToRetry(SendNotification notification, int attempt, String queue, int retryAfterSeconds) {
        publishToRetry(notification, attempt, queue, retryAfterSeconds, null);
    }
}
