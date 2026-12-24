package io.lolance.notification.market;

import io.lolance.notification.config.NotificationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class MarketPriceConfig {

    @Bean
    public MarketDataQuotesClient marketDataQuotesClient(
            NotificationProperties props,
            RestClient.Builder restClientBuilder) {
        return new MarketDataQuotesClientImpl(props, restClientBuilder);
    }
}
