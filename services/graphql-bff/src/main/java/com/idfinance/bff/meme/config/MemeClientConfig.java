package com.idfinance.bff.meme.config;

import com.idfinance.bff.core.util.HttpClientBuilder;
import com.idfinance.bff.meme.client.MemeClient;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@RequiredArgsConstructor
public class MemeClientConfig {

    private final HttpClientBuilder httpClientBuilder;

    @Value("${MEME_SERVICE_URL:http://localhost:8082}")
    private String memeServiceUrl;

    @Bean
    public MemeClient memeClient() {
        return httpClientBuilder.createHttpClient(memeServiceUrl, MemeClient.class);
    }
}