package io.lolance.notification.dispatch;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.observability.LogMasker;
import io.lolance.notification.observability.NotificationMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "notification.sender", havingValue = "telegram", matchIfMissing = false)
public class TelegramSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(TelegramSender.class);
    private static final LogMasker MASKER = new LogMasker();

    private final TelegramApiClient apiClient;
    private final CircuitBreaker circuitBreaker;
    private final MeterRegistry meterRegistry;
    private final NotificationMetrics metrics;

    public TelegramSender(TelegramApiClient apiClient,
                          CircuitBreaker telegramCircuitBreaker,
                          MeterRegistry meterRegistry,
                          NotificationMetrics metrics) {
        this.apiClient = apiClient;
        this.circuitBreaker = telegramCircuitBreaker;
        this.meterRegistry = meterRegistry;
        this.metrics = metrics;
    }

    @Override
    public SendOutcome send(SendNotification notification) {
        try {
            return circuitBreaker.executeSupplier(() -> doSend(notification));
        } catch (CallNotPermittedException ex) {
            log.warn("Circuit breaker OPEN for Telegram, notification={}", notification.notificationId());
            metrics.incrementCircuitBreakerOpen("telegram");
            return new SendOutcome.TemporaryFailure(new RuntimeException("Circuit breaker open", ex));
        } catch (TelegramServerException | TelegramApiClientImpl.TelegramApiException ex) {
            log.warn("Telegram temporary failure for notification={}: {}",
                    notification.notificationId(), MASKER.mask(ex.getMessage()));
            return new SendOutcome.TemporaryFailure(ex);
        }
    }

    private SendOutcome doSend(SendNotification notification) {
        var response = apiClient.sendMessage(notification.chatId(), notification.text(), "HTML");
        meterRegistry.counter("notification_telegram_requests_total", "status", String.valueOf(response.statusCode())).increment();

        log.debug("Telegram response: status={}, chatId={}", response.statusCode(), LogMasker.maskChatId(notification.chatId()));

        if (response.statusCode() >= 500) {
            throw new TelegramServerException("HTTP " + response.statusCode() + ": " + MASKER.mask(response.body()));
        }
        return TelegramResponseMapper.parse(response.statusCode(), response.body(), response.parsed());
    }

    private static final class TelegramServerException extends RuntimeException {
        TelegramServerException(String message) {
            super(message);
        }
    }
}