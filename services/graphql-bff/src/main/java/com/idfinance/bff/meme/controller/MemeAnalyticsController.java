package com.idfinance.bff.meme.controller;

import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeDetailDto;
import com.idfinance.bff.meme.dto.meme.ViralitySnapshotDto;
import com.idfinance.bff.meme.service.MemeAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.UUID;

@Controller
@RequiredArgsConstructor
public class MemeAnalyticsController {

    private final MemeAnalyticsService memeAnalyticsService;

    @QueryMapping
    public MemeDetailDto memeDetail(@Argument UUID id, @Argument int historyLimit) {
        return memeAnalyticsService.getMemeDetail(id, historyLimit);
    }

    @QueryMapping
    public MemeAnalyticsDto memeAnalytics(@Argument UUID id, @Argument int historyLimit) {
        return memeAnalyticsService.getMemeAnalytics(id, historyLimit);
    }

    @QueryMapping
    public List<ViralitySnapshotDto> memeVirality(@Argument UUID id, @Argument int limit) {
        return memeAnalyticsService.getViralityHistory(id, limit);
    }
}
