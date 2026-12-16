package io.lolance.notification.config;

import io.lolance.notification.dispatch.TelegramApiClient;
import io.lolance.notification.dispatch.TelegramApiClientImpl;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class TelegramConfig {

    /**
     * Created for both senders: the polling listener needs it even when notifications are logged
     * instead of delivered, and TelegramSender requires it as a constructor dependency.
     */
    @Bean
    public TelegramApiClient telegramApiClient(NotificationProperties props) {
        return new TelegramApiClientImpl(
                props.telegram().baseUrl(),
                props.telegram().botToken(),
                Duration.ofSeconds(2),
                Duration.ofSeconds(5)
        );
    }
}
