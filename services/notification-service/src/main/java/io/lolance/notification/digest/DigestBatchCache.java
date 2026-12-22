package io.lolance.notification.digest;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public class DigestBatchCache {

    private final LoadingCache<String, Map<UUID, ExchangePortfolioClient.PortfolioSnapshot>> portfolioCache;
    private final LoadingCache<String, List<MarketDataTopMoversClient.Mover>> topMoversCache;

    public DigestBatchCache(ExchangePortfolioClient portfolioClient, MarketDataTopMoversClient moversClient) {
        this.portfolioCache = Caffeine.newBuilder()
                .expireAfterWrite(30, TimeUnit.SECONDS)
                .maximumSize(1)
                .build(key -> portfolioClient.portfolios());

        this.topMoversCache = Caffeine.newBuilder()
                .expireAfterWrite(30, TimeUnit.SECONDS)
                .maximumSize(1)
                .build(key -> moversClient.topMovers());
    }

    public Map<UUID, ExchangePortfolioClient.PortfolioSnapshot> getPortfolios() {
        return portfolioCache.get("portfolios");
    }

    public List<MarketDataTopMoversClient.Mover> getTopMovers() {
        return topMoversCache.get("topMovers");
    }

    public void invalidate() {
        portfolioCache.invalidateAll();
        topMoversCache.invalidateAll();
    }
}