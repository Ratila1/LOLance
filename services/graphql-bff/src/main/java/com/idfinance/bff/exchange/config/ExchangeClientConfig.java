package com.idfinance.bff.exchange.config;

import com.idfinance.bff.core.util.HttpClientBuilder;
import com.idfinance.bff.exchange.client.ExchangeClient;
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
    public ExchangeClient exchangeClient() {
        return httpClientBuilder.createHttpClient(exchangeServiceUrl, ExchangeClient.class);
    }
}