package com.idfinance.bff.meme.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeDetailDto;
import com.idfinance.bff.meme.dto.meme.ViralitySnapshotDto;

import java.util.List;
import java.util.UUID;

public interface MemeAnalyticsService {
    MemeDetailDto getMemeDetail(AuthContext auth, UUID id, int historyLimit);

    MemeAnalyticsDto getMemeAnalytics(AuthContext auth, UUID id, int historyLimit);

    List<ViralitySnapshotDto> getViralityHistory(AuthContext auth, UUID id, int limit);
}
