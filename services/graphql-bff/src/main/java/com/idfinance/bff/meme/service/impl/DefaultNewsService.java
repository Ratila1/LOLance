package com.idfinance.bff.meme.service.impl;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.news.NewsDto;
import com.idfinance.bff.meme.dto.page.PageDto;
import com.idfinance.bff.meme.client.NewsClient;
import com.idfinance.bff.meme.service.NewsService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
@RequiredArgsConstructor
public class DefaultNewsService implements NewsService {

    private final NewsClient newsClient;
    private final MemeRequestValidator validator;

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public PageDto<NewsDto> getNews(AuthContext auth, String ticker, int page, int size) {
        validator.validatePagination(page, size);
        validator.validateNewsTicker(ticker);
        String normalizedTicker = ticker != null ? ticker.trim() : null;
        return newsClient.getNews(
                auth.normalizedBearer(),
                auth.apiKey(),
                normalizedTicker,
                page,
                size
        );
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    public int syncNews(AuthContext auth, String adminToken) {
        validator.validateAdminToken(adminToken);
        Map<String, Integer> result = newsClient.syncNews(
                auth.normalizedBearer(),
                auth.apiKey(),
                adminToken
        );
        return result != null ? result.getOrDefault("synced", 0) : 0;
    }
}
