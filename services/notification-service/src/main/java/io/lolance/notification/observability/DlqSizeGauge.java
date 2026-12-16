package io.lolance.notification.observability;

import io.lolance.notification.config.NotificationProperties;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.stereotype.Component;

@Component
public class DlqSizeGauge {

    public DlqSizeGauge(MeterRegistry registry, RabbitAdmin rabbitAdmin, NotificationProperties props) {
        String dlqName = props.bus().dlq();
        Gauge.builder("notification_dlq_size", rabbitAdmin, admin -> {
                    try {
                        QueueInformation info = admin.getQueueInfo(dlqName);
                        return info != null ? info.getMessageCount() : 0.0;
                    } catch (Exception e) {
                        return 0.0;
                    }
                })
                .description("Current number of messages in RabbitMQ DLQ")
                .register(registry);
    }
}
