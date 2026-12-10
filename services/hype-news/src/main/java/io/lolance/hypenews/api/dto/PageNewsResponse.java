package io.lolance.hypenews.api.dto;

import io.lolance.hypenews.model.News;

import java.util.List;

public record PageNewsResponse(
        List<News> items,
        String nextCursor
) {}
