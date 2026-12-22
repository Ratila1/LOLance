package com.lolance.memeservice.integration.hypenews;

import io.lolance.contracts.events.MemeDelisted;
import io.lolance.contracts.events.NewsPublished;
import com.lolance.memeservice.model.IngestionCheckpoint;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.NewsItem;
import com.lolance.memeservice.model.enums.DelistReason;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.NewsType;
import com.lolance.memeservice.repository.IngestionCheckpointRepository;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.NewsItemRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
public class HypeNewsSyncService {

    public static final String SOURCE_KEY = "hype-news";
    private static final int MAX_EXTERNAL_ID_LENGTH = 255;

    private final HypeNewsClient hypeNewsClient;
    private final HypeNewsProperties properties;
    private final IngestionCheckpointRepository checkpointRepository;
    private final NewsItemRepository newsItemRepository;
    private final MemeRepository memeRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    public HypeNewsSyncService(
        HypeNewsClient hypeNewsClient,
        HypeNewsProperties properties,
        IngestionCheckpointRepository checkpointRepository,
        NewsItemRepository newsItemRepository,
        MemeRepository memeRepository,
        ApplicationEventPublisher eventPublisher,
        PlatformTransactionManager transactionManager
    ) {
        this.hypeNewsClient = hypeNewsClient;
        this.properties = properties;
        this.checkpointRepository = checkpointRepository;
        this.newsItemRepository = newsItemRepository;
        this.memeRepository = memeRepository;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${meme.hype-news.poll-delay-ms:5000}")
    public void scheduledSync() {
        if (!properties.isEnabled()) {
            return;
        }
        syncNews();
    }

    public int syncNews() {
        String lastExternalId = checkpointRepository.findById(SOURCE_KEY)
            .map(IngestionCheckpoint::getLastExternalId)
            .orElse(null);

        // Fetch outside any database transaction so HTTP retries never hold a HikariCP connection.
        Optional<HypeNewsPageResponse> responseOpt = hypeNewsClient.fetchNews(
            lastExternalId,
            properties.getBatchSize()
        );
        if (responseOpt.isEmpty()) {
            return 0;
        }

        HypeNewsPageResponse response = responseOpt.get();
        Integer processed = transactionTemplate.execute(status -> persistBatch(response));
        int count = processed != null ? processed : 0;
        if (count > 0) {
            log.info("Synced {} news items from HypeNews, nextCursor={}", count, response.nextCursor());
        }
        return count;
    }

    private int persistBatch(HypeNewsPageResponse response) {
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
            if (nextCursor.length() > MAX_EXTERNAL_ID_LENGTH) {
                log.warn("Skipping HypeNews cursor exceeding {} chars (length={})", MAX_EXTERNAL_ID_LENGTH, nextCursor.length());
            } else {
                IngestionCheckpoint checkpoint = checkpointRepository.findById(SOURCE_KEY)
                    .orElseGet(() -> new IngestionCheckpoint(SOURCE_KEY));
                checkpoint.advance(nextCursor, Instant.now());
                checkpointRepository.save(checkpoint);
            }
        }
        return processed;
    }

    private void processNewsItem(HypeNewsItemDto item) {
        String externalMemeId = sanitizeExternalMemeId(item.externalMemeId(), item.newsId());
        Meme matchedMeme = findMemeByExternalId(externalMemeId);

        NewsItem newsItem = NewsItem.builder()
            .newsId(item.newsId())
            .externalMemeId(externalMemeId)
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
            io.lolance.contracts.events.NewsPublished.NewsType.valueOf(newsItem.getNewsType().name()),
            newsItem.getHeadline(),
            newsItem.getPublishedAt()
        ));

        if (item.type() == NewsType.BANNED && matchedMeme != null && matchedMeme.getStatus() != MemeStatus.ARCHIVED) {
            matchedMeme.delist(DelistReason.BANNED);
            memeRepository.save(matchedMeme);
            eventPublisher.publishEvent(MemeDelisted.of(
                matchedMeme.getId(),
                matchedMeme.getTicker(),
                io.lolance.contracts.events.MemeDelisted.DelistReason.valueOf(DelistReason.BANNED.name()),
                newsItem.getNewsId()
            ));
            log.info("Delisted meme ticker={} memeId={} due to BANNED newsId={}",
                matchedMeme.getTicker(), matchedMeme.getId(), newsItem.getNewsId());
        }
    }

    private String sanitizeExternalMemeId(String externalMemeId, java.util.UUID newsId) {
        if (externalMemeId == null || externalMemeId.isBlank()) {
            return null;
        }
        if (externalMemeId.length() > MAX_EXTERNAL_ID_LENGTH) {
            log.warn("HypeNews newsId={} has externalMemeId exceeding {} chars (length={}); storing null to avoid poison pill",
                newsId, MAX_EXTERNAL_ID_LENGTH, externalMemeId.length());
            return null;
        }
        return externalMemeId;
    }

    private Meme findMemeByExternalId(String externalMemeId) {
        if (externalMemeId == null || externalMemeId.isBlank()) {
            return null;
        }
        return memeRepository.findFirstByExternalIdOrderByCreatedAtDesc(externalMemeId).orElse(null);
    }
}
