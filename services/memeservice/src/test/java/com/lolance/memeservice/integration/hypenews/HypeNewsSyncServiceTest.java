package com.lolance.memeservice.integration.hypenews;

import io.lolance.contracts.events.MemeDelisted;
import io.lolance.contracts.events.NewsPublished;
import com.lolance.memeservice.model.IngestionCheckpoint;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.NewsItem;
import com.lolance.memeservice.model.enums.DelistReason;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.NewsType;
import com.lolance.memeservice.repository.IngestionCheckpointRepository;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.NewsItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HypeNewsSyncServiceTest {

    @Mock
    private HypeNewsClient hypeNewsClient;
    @Mock
    private IngestionCheckpointRepository checkpointRepository;
    @Mock
    private NewsItemRepository newsItemRepository;
    @Mock
    private MemeRepository memeRepository;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private PlatformTransactionManager transactionManager;

    private HypeNewsSyncService syncService;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any(TransactionDefinition.class)))
            .thenReturn(new SimpleTransactionStatus());
        HypeNewsProperties properties = new HypeNewsProperties();
        properties.setBatchSize(20);
        syncService = new HypeNewsSyncService(
            hypeNewsClient,
            properties,
            checkpointRepository,
            newsItemRepository,
            memeRepository,
            eventPublisher,
            transactionManager
        );
    }

    @Test
    void syncNewsDelistsMemeAndPublishesEventsOnBannedNews() {
        UUID newsId = UUID.randomUUID();
        Meme meme = Meme.builder()
            .ticker("STONKS")
            .title("Stonks Guy")
            .imagePath("stonks.webp")
            .contentType("image/webp")
            .source(MemeSource.STARTER)
            .externalId("ms-011")
            .status(MemeStatus.ACTIVE)
            .build();

        HypeNewsItemDto dto = new HypeNewsItemDto(
            newsId,
            "ms-011",
            NewsType.BANNED,
            "Stonks banned",
            "Regulator banned the meme",
            Instant.now()
        );

        when(checkpointRepository.findById(HypeNewsSyncService.SOURCE_KEY)).thenReturn(Optional.empty());
        when(hypeNewsClient.fetchNews(null, 20))
            .thenReturn(Optional.of(new HypeNewsPageResponse(List.of(dto), "n-001")));
        when(newsItemRepository.existsById(newsId)).thenReturn(false);
        when(memeRepository.findFirstByExternalIdOrderByCreatedAtDesc("ms-011")).thenReturn(Optional.of(meme));

        int synced = syncService.syncNews();

        assertThat(synced).isEqualTo(1);
        assertThat(meme.getStatus()).isEqualTo(MemeStatus.ARCHIVED);
        assertThat(meme.getDelistReason()).isEqualTo(DelistReason.BANNED);

        verify(newsItemRepository).save(any(NewsItem.class));
        verify(memeRepository).save(meme);

        ArgumentCaptor<Object> eventsCaptor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(2)).publishEvent(eventsCaptor.capture());
        assertThat(eventsCaptor.getAllValues()).hasSize(2);
        assertThat(eventsCaptor.getAllValues().get(0)).isInstanceOf(NewsPublished.class);
        assertThat(eventsCaptor.getAllValues().get(1)).isInstanceOf(MemeDelisted.class);

        MemeDelisted delisted = (MemeDelisted) eventsCaptor.getAllValues().get(1);
        assertThat(delisted.reason()).isEqualTo(io.lolance.contracts.events.MemeDelisted.DelistReason.BANNED);
        assertThat(delisted.newsId()).isEqualTo(newsId);
        assertThat(delisted.ticker()).isEqualTo("STONKS");

        ArgumentCaptor<IngestionCheckpoint> cpCaptor = ArgumentCaptor.forClass(IngestionCheckpoint.class);
        verify(checkpointRepository).save(cpCaptor.capture());
        assertThat(cpCaptor.getValue().getLastExternalId()).isEqualTo("n-001");
    }

    @Test
    void syncNewsSkipsDuplicateNewsIdAndHandlesUnknownMeme() {
        UUID existingId = UUID.randomUUID();
        UUID unknownMemeNewsId = UUID.randomUUID();

        HypeNewsItemDto duplicate = new HypeNewsItemDto(
            existingId, "ms-001", NewsType.TRENDING, "Old", "Old desc", Instant.now());
        HypeNewsItemDto unknownMemeNews = new HypeNewsItemDto(
            unknownMemeNewsId, "ms-999", NewsType.TRENDING, "Trending", "Desc", Instant.now());

        IngestionCheckpoint checkpoint = new IngestionCheckpoint(HypeNewsSyncService.SOURCE_KEY);
        checkpoint.advance("n-010", Instant.now());

        when(checkpointRepository.findById(HypeNewsSyncService.SOURCE_KEY)).thenReturn(Optional.of(checkpoint));
        when(hypeNewsClient.fetchNews("n-010", 20))
            .thenReturn(Optional.of(new HypeNewsPageResponse(List.of(duplicate, unknownMemeNews), "n-012")));
        when(newsItemRepository.existsById(existingId)).thenReturn(true);
        when(newsItemRepository.existsById(unknownMemeNewsId)).thenReturn(false);
        when(memeRepository.findFirstByExternalIdOrderByCreatedAtDesc("ms-999")).thenReturn(Optional.empty());

        int synced = syncService.syncNews();

        assertThat(synced).isEqualTo(1);
        verify(newsItemRepository, times(1)).save(any(NewsItem.class));
        verify(memeRepository, never()).save(any());
        verify(eventPublisher, times(1)).publishEvent(any(NewsPublished.class));
        assertThat(checkpoint.getLastExternalId()).isEqualTo("n-012");
    }

    @Test
    void syncNewsDoesNotAdvanceCursorWhenClientReturnsEmpty() {
        IngestionCheckpoint checkpoint = new IngestionCheckpoint(HypeNewsSyncService.SOURCE_KEY);
        checkpoint.advance("n-010", Instant.now());

        when(checkpointRepository.findById(HypeNewsSyncService.SOURCE_KEY)).thenReturn(Optional.of(checkpoint));
        when(hypeNewsClient.fetchNews("n-010", 20)).thenReturn(Optional.empty());

        int synced = syncService.syncNews();

        assertThat(synced).isZero();
        verify(checkpointRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void syncNewsStoresNullExternalMemeIdWhenValueExceedsColumnLimit() {
        UUID newsId = UUID.randomUUID();
        String oversizedExternalId = "x".repeat(300);
        HypeNewsItemDto dto = new HypeNewsItemDto(
            newsId,
            oversizedExternalId,
            NewsType.TRENDING,
            "Oversized external id",
            "Should not fail batch",
            Instant.now()
        );

        when(checkpointRepository.findById(HypeNewsSyncService.SOURCE_KEY)).thenReturn(Optional.empty());
        when(hypeNewsClient.fetchNews(null, 20))
            .thenReturn(Optional.of(new HypeNewsPageResponse(List.of(dto), "n-002")));
        when(newsItemRepository.existsById(newsId)).thenReturn(false);

        int synced = syncService.syncNews();

        assertThat(synced).isEqualTo(1);
        ArgumentCaptor<NewsItem> newsCaptor = ArgumentCaptor.forClass(NewsItem.class);
        verify(newsItemRepository).save(newsCaptor.capture());
        assertThat(newsCaptor.getValue().getExternalMemeId()).isNull();
        verify(memeRepository, never()).findFirstByExternalIdOrderByCreatedAtDesc(any());
    }
}
