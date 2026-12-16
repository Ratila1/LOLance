package com.idfinance.bff.meme.service.impl;

import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeDetailDto;
import com.idfinance.bff.meme.dto.meme.ViralitySnapshotDto;
import com.idfinance.bff.meme.client.MemeAnalyticsClient;
import com.idfinance.bff.meme.service.MemeAnalyticsService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DefaultMemeAnalyticsService implements MemeAnalyticsService {

    private final MemeAnalyticsClient memeAnalyticsClient;
    private final MemeRequestValidator validator;

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public MemeDetailDto getMemeDetail(UUID id, int historyLimit) {
        validator.validateId(id);
        validator.validateHistoryLimit(historyLimit);
        return memeAnalyticsClient.getMemeDetail(id, historyLimit);
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public MemeAnalyticsDto getMemeAnalytics(UUID id, int historyLimit) {
        validator.validateId(id);
        validator.validateHistoryLimit(historyLimit);
        return memeAnalyticsClient.getMemeAnalytics(id, historyLimit);
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public List<ViralitySnapshotDto> getViralityHistory(UUID id, int limit) {
        validator.validateId(id);
        validator.validateViralityLimit(limit);
        return memeAnalyticsClient.getViralityHistory(id, limit);
    }
}
