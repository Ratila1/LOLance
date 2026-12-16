package com.idfinance.bff.market_data.config;

import com.idfinance.bff.core.util.HttpClientBuilder;
import com.idfinance.bff.market_data.client.MarketDataClient;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@RequiredArgsConstructor
public class MarketDataClientConfig {

    private final HttpClientBuilder httpClientBuilder;

    @Value("${MARKET_DATA_SERVICE_URL:http://localhost:8083}")
    private String marketDataServiceUrl;

    @Bean
    public MarketDataClient marketDataClient() {
        return httpClientBuilder.createHttpClient(marketDataServiceUrl, MarketDataClient.class);
    }
}