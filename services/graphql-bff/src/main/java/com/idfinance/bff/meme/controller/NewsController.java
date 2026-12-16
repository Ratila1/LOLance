package com.idfinance.bff.meme.controller;

import com.idfinance.bff.meme.dto.news.NewsDto;
import com.idfinance.bff.meme.dto.page.PageDto;
import com.idfinance.bff.meme.service.NewsService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
public class NewsController {

    private final NewsService newsService;

    @QueryMapping
    public PageDto<NewsDto> news(
            @Argument String ticker,
            @Argument int page,
            @Argument int size
    ) {
        return newsService.getNews(ticker, page, size);
    }

    @MutationMapping
    public int syncNews(
            @ContextValue(name = "adminToken", required = false) String adminToken
    ) {
        return newsService.syncNews(adminToken);
    }
}
