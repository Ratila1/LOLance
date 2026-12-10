package io.lolance.hypenews.service;

import io.lolance.hypenews.api.dto.CreateNewsRequest;
import io.lolance.hypenews.api.dto.GetNewsRequest;
import io.lolance.hypenews.api.dto.PageNewsResponse;
import io.lolance.hypenews.model.News;

public interface NewsService {
    News createNews(CreateNewsRequest request);
    PageNewsResponse getNewsAfter(GetNewsRequest request);
}
