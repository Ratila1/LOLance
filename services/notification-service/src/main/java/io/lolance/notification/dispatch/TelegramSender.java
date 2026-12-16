package io.lolance.notification.dispatch;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "notification.sender", havingValue = "telegram", matchIfMissing = false)
public class TelegramSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(TelegramSender.class);

    private final TelegramApiClient apiClient;
    private final NotificationProperties props;
    private final MeterRegistry meterRegistry;

    public TelegramSender(TelegramApiClient apiClient, NotificationProperties props, MeterRegistry meterRegistry) {
        this.apiClient = apiClient;
        this.props = props;
        this.meterRegistry = meterRegistry;
    }

    @Override
    @CircuitBreaker(name = "telegram", fallbackMethod = "fallback")
    public SendOutcome send(SendNotification notification) {
        var response = apiClient.sendMessage(notification.chatId(), notification.text(), "HTML");
        
        meterRegistry.counter("notification_telegram_requests_total", "status", String.valueOf(response.statusCode())).increment();

        // Mask bot token in logs
        log.debug("Telegram response: status={}, chatId=***{}", response.statusCode(), 
                String.valueOf(notification.chatId()).substring(Math.max(0, String.valueOf(notification.chatId()).length() - 4)));

        return TelegramResponseMapper.parse(response.statusCode(), response.body());
    }

    private SendOutcome fallback(SendNotification notification, Exception ex) {
        log.warn("Circuit breaker open for Telegram, notification={}", notification.notificationId());
        meterRegistry.counter("notification_circuit_breaker_open_total", "service", "telegram").increment();
        return new SendOutcome.TemporaryFailure(new RuntimeException("Circuit breaker open", ex));
    }
}