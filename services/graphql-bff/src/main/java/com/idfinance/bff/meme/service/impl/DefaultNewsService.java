package com.idfinance.bff.meme.service.impl;

import com.idfinance.bff.meme.dto.news.NewsDto;
import com.idfinance.bff.meme.dto.page.PageDto;
import com.idfinance.bff.meme.client.NewsClient;
import com.idfinance.bff.meme.service.NewsService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
@RequiredArgsConstructor
public class DefaultNewsService implements NewsService {

    private final NewsClient newsClient;
    private final MemeRequestValidator validator;

    @Override
    public PageDto<NewsDto> getNews(String ticker, int page, int size) {
        validator.validatePagination(page, size);
        validator.validateNewsTicker(ticker);
        String normalizedTicker = ticker != null ? ticker.trim() : null;
        return newsClient.getNews(normalizedTicker, page, size);
    }

    @Override
    public int syncNews(String adminToken) {
        validator.validateAdminToken(adminToken);
        Map<String, Integer> result = newsClient.syncNews(adminToken);
        return result != null ? result.getOrDefault("synced", 0) : 0;
    }
}
