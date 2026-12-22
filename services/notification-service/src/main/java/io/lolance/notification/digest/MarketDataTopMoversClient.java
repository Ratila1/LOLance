package io.lolance.notification.digest;

import org.springframework.web.client.RestClient;

import java.util.List;

public interface MarketDataTopMoversClient {
    List<Mover> topMovers();

    record Mover(
            String ticker,
            double priceChangePercent,
            long lastPriceMinor
    ) {}
}