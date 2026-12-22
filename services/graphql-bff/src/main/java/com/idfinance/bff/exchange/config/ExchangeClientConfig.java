package com.idfinance.bff.exchange.config;

import com.idfinance.bff.core.util.HttpClientBuilder;
import com.idfinance.bff.exchange.client.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@RequiredArgsConstructor
public class ExchangeClientConfig {

    private final HttpClientBuilder httpClientBuilder;

    @Value("${EXCHANGE_SERVICE_URL:http://localhost:8081}")
    private String exchangeServiceUrl;

    @Bean
    public QuoteClient exchangeClient() {
        return httpClientBuilder.createHttpClient(exchangeServiceUrl, QuoteClient.class);
    }

    @Bean
    public AuthClient authClient() {
        return httpClientBuilder.createHttpClient(exchangeServiceUrl, AuthClient.class);
    }

    @Bean
    public InstrumentClient instrumentClient() {
        return httpClientBuilder.createHttpClient(exchangeServiceUrl, InstrumentClient.class);
    }

    @Bean
    public OrderClient orderClient() {
        return httpClientBuilder.createHttpClient(exchangeServiceUrl, OrderClient.class);
    }

    @Bean
    public PlayerClient playerClient() {
        return httpClientBuilder.createHttpClient(exchangeServiceUrl, PlayerClient.class);
    }

    @Bean
    public TradesClient tradesClient() {
        return httpClientBuilder.createHttpClient(exchangeServiceUrl, TradesClient.class);
    }

    @Bean
    public PortfolioClient portfolioClient() {
        return httpClientBuilder.createHttpClient(exchangeServiceUrl, PortfolioClient.class);
    }

    @Bean
    public MiniGameClient miniGameClient() {
        return httpClientBuilder.createHttpClient(exchangeServiceUrl, MiniGameClient.class);
    }
}