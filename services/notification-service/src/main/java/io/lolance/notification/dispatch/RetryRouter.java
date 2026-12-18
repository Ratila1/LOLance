package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import org.springframework.amqp.core.AmqpTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Component
public class RetryRouter {

    private static final List<String> QUEUE_SUFFIXES = List.of(
            ".retry.5s",
            ".retry.15s",
            ".retry.45s",
            ".retry.2m",
            ".retry.5m"
    );

    private static final List<String> ROUTING_KEYS = List.of(
            "retry.5s",
            "retry.15s",
            "retry.45s",
            "retry.2m",
            "retry.5m"
    );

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
        int index = Math.min(Math.max(attempt, 0), QUEUE_SUFFIXES.size() - 1);
        return queueNameForIndex(index);
    }

    public int jitteredExpirationMs(int baseMs) {
        double jitter = 1.0 + (ThreadLocalRandom.current().nextDouble() - 0.5) * 0.3;
        int jittered = (int) (baseMs * jitter);
        int minFloor = baseMs >= 1000 ? 1000 : Math.max(50, baseMs / 2);
        return Math.max(minFloor, Math.min(baseMs, jittered));
    }

    private String findQueueForAtLeast(int requiredMs) {
        var intervals = props.retry().intervalsMs();
        for (int i = 0; i < intervals.size(); i++) {
            if (intervals.get(i) >= requiredMs) {
                return queueNameForIndex(Math.min(i, QUEUE_SUFFIXES.size() - 1));
            }
        }
        return queueNameForIndex(QUEUE_SUFFIXES.size() - 1);
    }

    private String queueNameForIndex(int index) {
        return props.bus().sendQueue() + QUEUE_SUFFIXES.get(index);
    }

    private int indexForQueue(String queue) {
        for (int i = 0; i < QUEUE_SUFFIXES.size(); i++) {
            if (queue.endsWith(QUEUE_SUFFIXES.get(i))) {
                return i;
            }
        }
        return QUEUE_SUFFIXES.size() - 1;
    }

    private String routingKeyForQueue(String queue) {
        return ROUTING_KEYS.get(indexForQueue(queue));
    }

    private int ttlForQueue(String queue) {
        var intervals = props.retry().intervalsMs();
        int index = Math.min(indexForQueue(queue), intervals.size() - 1);
        return intervals.get(index);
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
                notification.digestDay(),
                notification.createdAt(),
                nextAttempt
        );

        int queueTtlMs = ttlForQueue(queue);
        int expirationMs = retryAfterSeconds > 0
                ? Math.min(queueTtlMs, Math.max(Math.min(1000, queueTtlMs), retryAfterSeconds * 1000))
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
