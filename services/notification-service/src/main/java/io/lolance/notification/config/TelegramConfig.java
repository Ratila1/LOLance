package io.lolance.notification.config;

import io.lolance.notification.dispatch.LogSender;
import io.lolance.notification.dispatch.NotificationSender;
import io.lolance.notification.dispatch.TelegramApiClient;
import io.lolance.notification.dispatch.TelegramApiClientImpl;
import io.lolance.notification.dispatch.TelegramSender;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class TelegramConfig {

    @Bean
    @ConditionalOnProperty(name = "notification.sender", havingValue = "telegram", matchIfMissing = false)
    public TelegramApiClient telegramApiClient(NotificationProperties props) {
        return new TelegramApiClientImpl(
                props.telegram().botToken(),
                Duration.ofSeconds(2),
                Duration.ofSeconds(5)
        );
    }

    @Bean
    @ConditionalOnProperty(name = "notification.sender", havingValue = "telegram", matchIfMissing = false)
    public NotificationSender telegramSender(TelegramApiClient apiClient, NotificationProperties props, io.micrometer.core.instrument.MeterRegistry meterRegistry) {
        return new TelegramSender(apiClient, props, meterRegistry);
    }

    @Bean
    @ConditionalOnProperty(name = "notification.sender", havingValue = "log", matchIfMissing = true)
    public NotificationSender logSender(io.micrometer.core.instrument.MeterRegistry meterRegistry) {
        return new LogSender(meterRegistry);
    }
}