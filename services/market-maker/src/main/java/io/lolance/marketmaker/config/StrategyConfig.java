package io.lolance.marketmaker.config;

import io.lolance.marketmaker.strategy.QuotingStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class StrategyConfig {

    @Bean
    QuotingStrategy quotingStrategy(MarketMakerProperties properties) {
        return QuotingStrategy.from(properties);
    }
}
