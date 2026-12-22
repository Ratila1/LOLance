package com.idfinance.bff.meme.client;

import com.idfinance.bff.meme.dto.news.NewsDto;
import com.idfinance.bff.meme.dto.page.PageDto;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.Map;

@HttpExchange
public interface NewsClient {

    @GetExchange("/api/news")
    PageDto<NewsDto> getNews(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam(value = "ticker", required = false) String ticker,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size
    );

    @PostExchange("/admin/sync/news")
    Map<String, Integer> syncNews(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestHeader(value = "X-Admin-Token", required = false) String adminToken
    );
}
