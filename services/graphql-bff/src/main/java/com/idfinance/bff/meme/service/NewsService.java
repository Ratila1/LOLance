package com.idfinance.bff.meme.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.news.NewsDto;
import com.idfinance.bff.meme.dto.page.PageDto;

public interface NewsService {
    PageDto<NewsDto> getNews(AuthContext auth, String ticker, int page, int size);

    int syncNews(AuthContext auth, String adminToken);
}
