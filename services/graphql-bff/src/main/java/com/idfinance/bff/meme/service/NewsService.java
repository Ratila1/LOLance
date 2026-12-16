package com.idfinance.bff.meme.service;

import com.idfinance.bff.meme.dto.news.NewsDto;
import com.idfinance.bff.meme.dto.page.PageDto;

public interface NewsService {
    PageDto<NewsDto> getNews(String ticker, int page, int size);

    int syncNews(String adminToken);
}
