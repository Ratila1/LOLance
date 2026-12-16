package com.idfinance.bff.meme.config;

import com.idfinance.bff.core.util.HttpClientBuilder;
import com.idfinance.bff.meme.client.MemeAnalyticsClient;
import com.idfinance.bff.meme.client.MemeClient;
import com.idfinance.bff.meme.client.MemeReactionClient;
import com.idfinance.bff.meme.client.NewsClient;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
@RequiredArgsConstructor
public class MemeClientConfig {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(30);

    private final HttpClientBuilder httpClientBuilder;

    @Value("${MEME_SERVICE_URL:http://localhost:8080}")
    private String memeServiceUrl;

    @Bean
    public MemeClient memeClient() {
        return createClient(MemeClient.class);
    }

    @Bean
    public MemeAnalyticsClient memeAnalyticsClient() {
        return createClient(MemeAnalyticsClient.class);
    }

    @Bean
    public MemeReactionClient memeReactionClient() {
        return createClient(MemeReactionClient.class);
    }

    @Bean
    public NewsClient newsClient() {
        return createClient(NewsClient.class);
    }

    private <T> T createClient(Class<T> clientType) {
        return httpClientBuilder.createHttpClient(
                memeServiceUrl,
                clientType,
                CONNECT_TIMEOUT,
                RESPONSE_TIMEOUT
        );
    }
}
