package io.lolance.notification.dispatch;

import io.lolance.notification.domain.SendNotification;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "notification.sender", havingValue = "log", matchIfMissing = true)
public class LogSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(LogSender.class);
    private final MeterRegistry meterRegistry;

    public LogSender(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @Override
    public SendOutcome send(SendNotification notification) {
        // Mask chat_id in logs
        String maskedChatId = "****" + String.valueOf(notification.chatId()).substring(Math.max(0, String.valueOf(notification.chatId()).length() - 4));
        
        log.info("NOTIFICATION [{}] chatId={} kind={} text={}", 
                notification.notificationId(), maskedChatId, notification.kind(), notification.text());

        meterRegistry.counter("notification_log_sent_total", "kind", notification.kind().name()).increment();

        return new SendOutcome.Delivered(0); // messageId = 0 for log sender
    }
}