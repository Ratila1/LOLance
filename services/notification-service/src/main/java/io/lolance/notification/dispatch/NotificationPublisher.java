package io.lolance.notification.dispatch;

import io.lolance.notification.domain.SendNotification;
import org.springframework.amqp.core.AmqpTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
public class NotificationPublisher {

    private final AmqpTemplate amqpTemplate;
    private final String exchange;
    private final String routingKey;

    public NotificationPublisher(AmqpTemplate amqpTemplate,
                                 @Qualifier("notificationProperties") NotificationProperties props) {
        this.amqpTemplate = amqpTemplate;
        this.exchange = props.bus().exchange();
        this.routingKey = "send";
    }

    public void publish(SendNotification notification) {
        amqpTemplate.convertAndSend(exchange, routingKey, notification, message -> {
            message.getMessageProperties().setHeader("x-attempt", 0);
            message.getMessageProperties().setHeader("traceparent", java.util.UUID.randomUUID().toString());
            return message;
        });
    }
}