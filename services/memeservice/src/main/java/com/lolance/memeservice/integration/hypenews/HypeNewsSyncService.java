package com.lolance.memeservice.integration.hypenews;

import com.lolance.memeservice.event.MemeDelisted;
import com.lolance.memeservice.event.NewsPublished;
import com.lolance.memeservice.model.IngestionCheckpoint;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.NewsItem;
import com.lolance.memeservice.model.enums.DelistReason;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.NewsType;
import com.lolance.memeservice.repository.IngestionCheckpointRepository;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.NewsItemRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class HypeNewsSyncService {

    public static final String SOURCE_KEY = "hype-news";

    private final HypeNewsClient hypeNewsClient;
    private final HypeNewsProperties properties;
    private final IngestionCheckpointRepository checkpointRepository;
    private final NewsItemRepository newsItemRepository;
    private final MemeRepository memeRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Scheduled(fixedDelayString = "${meme.hype-news.poll-delay-ms:5000}")
    public void scheduledSync() {
        if (!properties.isEnabled()) {
            return;
        }
        syncNews();
    }

    @Transactional
    public int syncNews() {
        IngestionCheckpoint checkpoint = checkpointRepository.findById(SOURCE_KEY)
            .orElseGet(() -> new IngestionCheckpoint(SOURCE_KEY));

        Optional<HypeNewsPageResponse> responseOpt = hypeNewsClient.fetchNews(
            checkpoint.getLastExternalId(),
            properties.getBatchSize()
        );
        if (responseOpt.isEmpty()) {
            return 0;
        }

        HypeNewsPageResponse response = responseOpt.get();
        List<HypeNewsItemDto> items = response.items() != null ? response.items() : List.of();
        int processed = 0;

        for (HypeNewsItemDto item : items) {
            if (item.newsId() == null || newsItemRepository.existsById(item.newsId())) {
                continue;
            }
            processNewsItem(item);
            processed++;
        }

        String nextCursor = response.nextCursor();
        if (nextCursor != null && !nextCursor.isBlank()) {
            checkpoint.advance(nextCursor, Instant.now());
            checkpointRepository.save(checkpoint);
        }

        if (processed > 0) {
            log.info("Synced {} news items from HypeNews, nextCursor={}", processed, nextCursor);
        }
        return processed;
    }

    private void processNewsItem(HypeNewsItemDto item) {
        Meme matchedMeme = findMemeByExternalId(item.externalMemeId());

        NewsItem newsItem = NewsItem.builder()
            .newsId(item.newsId())
            .externalMemeId(item.externalMemeId())
            .memeId(matchedMeme != null ? matchedMeme.getId() : null)
            .ticker(matchedMeme != null ? matchedMeme.getTicker() : null)
            .newsType(item.type())
            .headline(item.headline() != null ? item.headline() : "")
            .description(item.description())
            .publishedAt(item.publishedAt())
            .build();
        newsItemRepository.save(newsItem);

        eventPublisher.publishEvent(NewsPublished.of(
            newsItem.getNewsId(),
            newsItem.getMemeId(),
            newsItem.getTicker(),
            newsItem.getNewsType(),
            newsItem.getHeadline(),
            newsItem.getPublishedAt()
        ));

        if (item.type() == NewsType.BANNED && matchedMeme != null && matchedMeme.getStatus() != MemeStatus.ARCHIVED) {
            matchedMeme.delist(DelistReason.BANNED);
            memeRepository.save(matchedMeme);
            eventPublisher.publishEvent(MemeDelisted.of(
                matchedMeme.getId(),
                matchedMeme.getTicker(),
                DelistReason.BANNED,
                newsItem.getNewsId()
            ));
            log.info("Delisted meme ticker={} memeId={} due to BANNED newsId={}",
                matchedMeme.getTicker(), matchedMeme.getId(), newsItem.getNewsId());
        }
    }

    private Meme findMemeByExternalId(String externalMemeId) {
        if (externalMemeId == null || externalMemeId.isBlank()) {
            return null;
        }
        return memeRepository.findFirstByExternalIdOrderByCreatedAtDesc(externalMemeId).orElse(null);
    }
}
