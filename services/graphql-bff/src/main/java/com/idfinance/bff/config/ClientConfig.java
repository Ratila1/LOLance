package com.idfinance.bff.config;

import com.idfinance.bff.client.ExchangeClient;
import com.idfinance.bff.client.MarketDataClient;
import com.idfinance.bff.client.MemeClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.support.WebClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

@Configuration
public class ClientConfig {

    @Value("${MEME_SERVICE_URL:}")
    public String memeServiceUrl;

    @Value("${MARKET_DATA_SERVICE_URL:}")
    public String marketDataServiceUrl;

    @Value("${EXCHANGE_SERVICE_URL:}")
    public String exchangeServiceUrl;

    @Bean
    public MemeClient memeClient() {
        WebClient webClient = WebClient.builder()
                .baseUrl(memeServiceUrl)
                .build();

        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        HttpServiceProxyFactory factory = HttpServiceProxyFactory.builderFor(adapter)
                .build();

        return factory.createClient(MemeClient.class);
    }

    @Bean
    public MarketDataClient marketDataClient() {
        WebClient webClient = WebClient.builder()
                .baseUrl(marketDataServiceUrl)
                .build();

        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        HttpServiceProxyFactory factory = HttpServiceProxyFactory.builderFor(adapter)
                .build();

        return factory.createClient(MarketDataClient.class);
    }

    @Bean
    public ExchangeClient exchangeClient() {
        WebClient webClient = WebClient.builder()
                .baseUrl(exchangeServiceUrl)
                .build();

        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        HttpServiceProxyFactory factory = HttpServiceProxyFactory.builderFor(adapter)
                .build();

        return factory.createClient(ExchangeClient.class);
    }
}