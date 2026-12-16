package com.lolance.memeservice.integration.hypenews;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "meme.hype-news")
public class HypeNewsProperties {

    private boolean enabled = true;
    private String baseUrl = "http://localhost:8092";
    private String newsPath = "/news";
    private int batchSize = 20;
    private long pollDelayMs = 5000L;
    private int connectTimeoutMs = 1000;
    private int readTimeoutMs = 3000;
}
