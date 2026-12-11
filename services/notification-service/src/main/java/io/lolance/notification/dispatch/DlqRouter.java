package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import org.springframework.amqp.core.AmqpTemplate;
import org.springframework.stereotype.Component;

@Component
public class DlqRouter {

    private final AmqpTemplate amqpTemplate;
    private final NotificationProperties props;

    public DlqRouter(AmqpTemplate amqpTemplate, NotificationProperties props) {
        this.amqpTemplate = amqpTemplate;
        this.props = props;
    }

    public void toDlq(SendNotification msg) {
        // Update status to FAILED_PERMANENT in DB (caller should do this)
        
        // Publish to DLQ with attempt=5
        var dlqMessage = new SendNotification(
                msg.notificationId(),
                msg.subscriptionId(),
                msg.playerId(),
                msg.chatId(),
                msg.kind(),
                msg.text(),
                msg.createdAt(),
                5
        );

        amqpTemplate.convertAndSend(props.bus().retryExchange(), "dlq", dlqMessage, message -> {
            message.getMessageProperties().setHeader("x-attempt", 5);
            // Copy traceparent header
            return message;
        });
    }
}