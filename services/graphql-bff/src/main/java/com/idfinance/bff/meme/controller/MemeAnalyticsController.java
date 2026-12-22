package com.idfinance.bff.meme.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeDetailDto;
import com.idfinance.bff.meme.dto.meme.ViralitySnapshotDto;
import com.idfinance.bff.meme.service.MemeAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.UUID;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class MemeAnalyticsController {

    private final MemeAnalyticsService memeAnalyticsService;

    @QueryMapping
    public MemeDetailDto memeDetail(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument UUID id,
            @Argument int historyLimit
    ) {
        return memeAnalyticsService.getMemeDetail(safeAuth(auth), id, historyLimit);
    }

    @QueryMapping
    public MemeAnalyticsDto memeAnalytics(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument UUID id,
            @Argument int historyLimit
    ) {
        return memeAnalyticsService.getMemeAnalytics(safeAuth(auth), id, historyLimit);
    }

    @QueryMapping
    public List<ViralitySnapshotDto> memeVirality(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument UUID id,
            @Argument int limit
    ) {
        return memeAnalyticsService.getViralityHistory(safeAuth(auth), id, limit);
    }
}
