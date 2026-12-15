package com.lolance.memeservice.service;

import com.lolance.memeservice.dto.CreateMemeCommentRequest;
import com.lolance.memeservice.dto.CreateMemeRequest;
import com.lolance.memeservice.dto.IngestedMemeDto;
import com.lolance.memeservice.dto.MemeAnalyticsResponse;
import com.lolance.memeservice.dto.MemeCommentResponse;
import com.lolance.memeservice.dto.MemeDetailResponse;
import com.lolance.memeservice.dto.MemeReactionRequest;
import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.dto.NewsResponse;
import com.lolance.memeservice.dto.SpecReactionRequest;
import com.lolance.memeservice.dto.ViralitySnapshotResponse;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface MemeService {

    Page<MemeResponse> getMemes(Set<String> tags, Pageable pageable);

    Page<MemeResponse> searchMemes(String query, Set<String> tags, Instant from, Instant to, Pageable pageable);

    MemeResponse getMeme(UUID id);

    MemeDetailResponse getMemeDetail(UUID id, int historyLimit);

    MemeAnalyticsResponse getMemeAnalytics(UUID id, int historyLimit);

    Page<MemeCommentResponse> getMemeComments(UUID id, Pageable pageable);

    MemeCommentResponse addMemeComment(UUID id, CreateMemeCommentRequest request);

    MemeAnalyticsResponse recordReactions(UUID id, MemeReactionRequest request);

    List<ViralitySnapshotResponse> getViralityHistory(UUID id, int limit);

    MemeImageData getMemeImage(UUID id);

    MemeResponse createMeme(CreateMemeRequest request);

    MemeResponse ingestMeme(IngestedMemeDto dto);

    void archiveMeme(UUID id);

    MemeResponse getMemeByIdOrTicker(String idOrTicker);

    List<MemeResponse> getMemesBatch(List<String> tickers);

    void delistMeme(String idOrTicker);

    void publishReactionEvent(String idOrTicker, SpecReactionRequest request);

    Page<NewsResponse> getNews(String ticker, Pageable pageable);

    record MemeImageData(Resource resource, String contentType) {
    }
}
