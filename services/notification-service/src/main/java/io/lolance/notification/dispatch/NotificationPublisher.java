package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.observability.NotificationMetrics;
import org.springframework.amqp.core.AmqpTemplate;
import org.springframework.stereotype.Component;

@Component
public class NotificationPublisher {

    private final AmqpTemplate amqpTemplate;
    private final NotificationMetrics metrics;
    private final String exchange;
    private final String sendRoutingKey;
    private final String digestDelayRoutingKey;

    public NotificationPublisher(AmqpTemplate amqpTemplate,
                                 NotificationProperties props,
                                 NotificationMetrics metrics) {
        this.amqpTemplate = amqpTemplate;
        this.metrics = metrics;
        this.exchange = props.bus().exchange();
        this.sendRoutingKey = "send";
        this.digestDelayRoutingKey = "digest.delay";
    }

    public void publish(SendNotification notification) {
        publish(exchange, sendRoutingKey, notification, 0);
    }

    public void publish(SendNotification notification, long expirationMs) {
        publish(exchange, digestDelayRoutingKey, notification, expirationMs);
    }

    private void publish(String exchange, String routingKey, SendNotification notification, long expirationMs) {
        amqpTemplate.convertAndSend(exchange, routingKey, notification, message -> {
            message.getMessageProperties().setHeader("x-attempt", notification.attempt());
            if (expirationMs > 0) {
                message.getMessageProperties().setExpiration(String.valueOf(expirationMs));
            }
            return message;
        });
        metrics.incrementRabbitPublished(exchange, routingKey);
    }
}
