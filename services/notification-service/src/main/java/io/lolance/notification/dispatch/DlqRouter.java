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
        toDlq(msg, null);
    }

    public void toDlq(SendNotification msg, String traceparent) {
        var dlqMessage = new SendNotification(
                msg.notificationId(),
                msg.subscriptionId(),
                msg.playerId(),
                msg.chatId(),
                msg.kind(),
                msg.text(),
                msg.digestDay(),
                msg.createdAt(),
                5
        );

        amqpTemplate.convertAndSend(props.bus().retryExchange(), "dlq", dlqMessage, message -> {
            message.getMessageProperties().setHeader("x-attempt", 5);
            if (traceparent != null && !traceparent.isBlank()) {
                message.getMessageProperties().setHeader("traceparent", traceparent);
            }
            return message;
        });
    }
}
