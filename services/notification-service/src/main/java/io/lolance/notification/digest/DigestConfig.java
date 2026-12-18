package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Clock;

@Configuration
public class DigestConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public ExchangePortfolioClient exchangePortfolioClient(NotificationProperties props, RestClient.Builder restClientBuilder) {
        return new ExchangePortfolioClientImpl(props, restClientBuilder);
    }

    @Bean
    public MarketDataTopMoversClient marketDataTopMoversClient(NotificationProperties props, RestClient.Builder restClientBuilder) {
        return new MarketDataTopMoversClientImpl(props, restClientBuilder);
    }

    @Bean
    public DigestBatchCache digestBatchCache(ExchangePortfolioClient portfolioClient, MarketDataTopMoversClient moversClient) {
        return new DigestBatchCache(portfolioClient, moversClient);
    }

    @Bean
    public DigestContentBuilder digestContentBuilder(
            org.jooq.DSLContext dsl,
            DigestBatchCache batchCache,
            NotificationProperties props,
            Clock clock) {
        return new DigestContentBuilder(dsl, batchCache, props, clock);
    }
}