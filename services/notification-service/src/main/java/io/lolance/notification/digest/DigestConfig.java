package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class DigestConfig {

    @Bean
    public ExchangePortfolioClient exchangePortfolioClient(NotificationProperties props) {
        return new ExchangePortfolioClientImpl(props);
    }

    @Bean
    public MarketDataTopMoversClient marketDataTopMoversClient(NotificationProperties props) {
        return new MarketDataTopMoversClientImpl(props);
    }

    @Bean
    public DigestBatchCache digestBatchCache(ExchangePortfolioClient portfolioClient, MarketDataTopMoversClient moversClient) {
        return new DigestBatchCache(portfolioClient, moversClient);
    }

    @Bean
    public DigestContentBuilder digestContentBuilder(
            org.jooq.DSLContext dsl,
            DigestBatchCache batchCache,
            NotificationProperties props) {
        return new DigestContentBuilder(dsl, batchCache, props);
    }
}