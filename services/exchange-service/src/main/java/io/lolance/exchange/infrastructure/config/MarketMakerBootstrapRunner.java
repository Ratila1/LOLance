package io.lolance.exchange.infrastructure.config;

import io.lolance.exchange.application.core.MemeEventService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class MarketMakerBootstrapRunner implements ApplicationRunner {
    private final MemeEventService memeEventService;

    public MarketMakerBootstrapRunner(MemeEventService memeEventService) {
        this.memeEventService = memeEventService;
    }

    @Override
    public void run(ApplicationArguments args) {
        memeEventService.ensureMarketMakerPlayer();
    }
}
