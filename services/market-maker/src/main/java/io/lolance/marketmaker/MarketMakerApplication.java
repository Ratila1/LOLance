package io.lolance.marketmaker;

import io.lolance.marketmaker.config.MarketMakerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class MarketMakerApplication {

    private static final Logger log = LoggerFactory.getLogger(MarketMakerApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(MarketMakerApplication.class, args);
    }

    /**
     * The API key is required for every authenticated exchange call, but a missing key must not
     * crash local runs (the exchange answers 401 and the engine logs it once per cycle).
     * The key itself is never logged.
     */
    @Bean
    ApplicationRunner apiKeyPresenceCheck(MarketMakerProperties properties) {
        return args -> {
            if (properties.apiKey() == null || properties.apiKey().isBlank()) {
                log.warn("reason=api_key_missing hint=set_MM_API_KEY authenticated_requests_will_fail");
            }
        };
    }
}
