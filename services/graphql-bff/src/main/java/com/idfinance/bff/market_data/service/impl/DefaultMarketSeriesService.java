package com.idfinance.bff.market_data.service.impl;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.candle.CandleDto;
import com.idfinance.bff.market_data.dto.candle.MarketSeriesDto;
import com.idfinance.bff.market_data.service.CandleService;
import com.idfinance.bff.market_data.service.MarketSeriesService;
import com.idfinance.bff.market_data.service.MarketQuoteService;
import com.idfinance.bff.market_data.validator.MarketDataRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;

@Service
public class DefaultMarketSeriesService implements MarketSeriesService {

    private static final int MAX_CONCURRENT_TICKER_REQUESTS = 8;

    private final CandleService candleService;
    private final MarketQuoteService marketQuoteService;
    private final MarketDataRequestValidator validator;
    private final Executor taskExecutor;

    public DefaultMarketSeriesService(
            CandleService candleService,
            MarketQuoteService marketQuoteService,
            MarketDataRequestValidator validator,
            @Qualifier("bffTaskExecutor") Executor taskExecutor
    ) {
        this.candleService = candleService;
        this.marketQuoteService = marketQuoteService;
        this.validator = validator;
        this.taskExecutor = taskExecutor;
    }

    @Override
    @CircuitBreaker(name = "market-data-service")
    @Retry(name = "market-data-service")
    public MarketSeriesDto getSeries(AuthContext auth, String ticker, String interval, int limit) {
        validator.validateCandles(ticker, interval, null, null, limit);
        List<CandleDto> candles = candleService.getCandles(auth, ticker, interval, null, null, limit);
        if (candles != null && !candles.isEmpty()) {
            return new MarketSeriesDto(ticker, interval, candles, false);
        }
        List<CandleDto> indicative = marketQuoteService.getQuoteSeries(auth, ticker, interval, limit);
        return new MarketSeriesDto(ticker, interval, indicative != null ? indicative : List.of(), true);
    }

    @Override
    @CircuitBreaker(name = "market-data-service")
    @Retry(name = "market-data-service")
    public List<MarketSeriesDto> getSeriesBatch(AuthContext auth, List<String> tickers, String interval, int limit) {
        List<String> normalized = validator.normalizeTickers(tickers);
        validator.validateCandles(normalized.getFirst(), interval, null, null, limit);
        Semaphore permits = new Semaphore(MAX_CONCURRENT_TICKER_REQUESTS);
        List<CompletableFuture<MarketSeriesDto>> futures = new ArrayList<>(normalized.size());
        for (String ticker : normalized) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                permits.acquireUninterruptibly();
                try {
                    return getSeries(auth, ticker, interval, limit);
                } catch (RuntimeException ex) {
                    return new MarketSeriesDto(ticker, interval, List.of(), false);
                } finally {
                    permits.release();
                }
            }, taskExecutor));
        }
        List<MarketSeriesDto> result = new ArrayList<>(normalized.size());
        for (CompletableFuture<MarketSeriesDto> future : futures) {
            result.add(future.join());
        }
        return result;
    }
}
