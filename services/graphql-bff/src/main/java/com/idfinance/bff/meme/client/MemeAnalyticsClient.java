package com.idfinance.bff.meme.client;

import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeDetailDto;
import com.idfinance.bff.meme.dto.meme.ViralitySnapshotDto;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;
import java.util.UUID;

@HttpExchange
public interface MemeAnalyticsClient {

    @GetExchange("/api/v1/memes/{id}/detail")
    MemeDetailDto getMemeDetail(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("id") UUID id,
            @RequestParam(value = "historyLimit", defaultValue = "20") int historyLimit
    );

    @GetExchange("/api/v1/memes/{id}/analytics")
    MemeAnalyticsDto getMemeAnalytics(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("id") UUID id,
            @RequestParam(value = "historyLimit", defaultValue = "20") int historyLimit
    );

    @GetExchange("/api/v1/memes/{id}/virality")
    List<ViralitySnapshotDto> getViralityHistory(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("id") UUID id,
            @RequestParam(value = "limit", defaultValue = "50") int limit
    );
}
