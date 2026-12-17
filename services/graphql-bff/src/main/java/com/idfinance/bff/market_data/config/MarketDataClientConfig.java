package com.idfinance.bff.market_data.config;

import com.idfinance.bff.core.util.HttpClientBuilder;
import com.idfinance.bff.market_data.client.CandleClient;
import com.idfinance.bff.market_data.client.HypeClient;
import com.idfinance.bff.market_data.client.LeaderboardClient;
import com.idfinance.bff.market_data.client.MarketQuoteClient;
import com.idfinance.bff.market_data.client.MoversClient;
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
    public MarketQuoteClient marketQuoteClient() {
        return createClient(MarketQuoteClient.class);
    }

    @Bean
    public CandleClient candleClient() {
        return createClient(CandleClient.class);
    }

    @Bean
    public HypeClient hypeClient() {
        return createClient(HypeClient.class);
    }

    @Bean
    public MoversClient moversClient() {
        return createClient(MoversClient.class);
    }

    @Bean
    public LeaderboardClient leaderboardClient() {
        return createClient(LeaderboardClient.class);
    }

    private <T> T createClient(Class<T> clientType) {
        return httpClientBuilder.createHttpClient(marketDataServiceUrl, clientType);
    }
}
