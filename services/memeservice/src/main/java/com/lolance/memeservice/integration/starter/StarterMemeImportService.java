package com.lolance.memeservice.integration.starter;

import com.lolance.memeservice.event.MemeListed;
import com.lolance.memeservice.integration.exchange.MemeListingPolicy;
import com.lolance.memeservice.mapper.MemeMapper;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.MemeViralitySnapshot;
import com.lolance.memeservice.model.Tag;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeViralitySnapshotRepository;
import com.lolance.memeservice.service.MemeStorageService;
import com.lolance.memeservice.service.TagService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class StarterMemeImportService {

    private final MemeRepository memeRepository;
    private final MemeViralitySnapshotRepository snapshotRepository;
    private final TagService tagService;
    private final MemeStorageService storageService;
    private final MemeMapper memeMapper;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Value("${meme.listing.initial-price-minor:1000}")
    private long initialPriceMinor = MemeListed.DEFAULT_INITIAL_PRICE_MINOR;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private MemeListingPolicy listingPolicy;

    @Transactional
    public boolean importIfAbsent(StarterMemeRow row) {
        String ticker = row.ticker().trim().toUpperCase(Locale.ROOT);
        if (!ticker.matches("[A-Z0-9][A-Z0-9-]{1,15}")) {
            log.warn("Skipping starter meme with invalid ticker, id={}", row.id());
            return false;
        }
        if (memeRepository.findByTicker(ticker).isPresent()) {
            return false;
        }
        if (row.phash() != null && !row.phash().isBlank() && memeRepository.existsByPhash(row.phash())) {
            return false;
        }

        MemeStorageService.StoredImage stored = storageService.saveBytes(row.imageData(), row.contentType());
        try {
            Set<String> tagNames = new HashSet<>(row.tags());
            if (row.source().getDefaultTag() != null) {
                tagNames.add(row.source().getDefaultTag());
            }
            Set<Tag> tags = tagService.resolveTags(tagNames);

            Meme meme = Meme.builder()
                .ticker(ticker)
                .title(row.title().trim())
                .description(row.description())
                .imagePath(stored.relativePath())
                .contentType(row.contentType())
                .fileSizeBytes(stored.sizeBytes())
                .phash(row.phash())
                .source(row.source() != null ? row.source() : MemeSource.STARTER)
                .externalId(row.id().toString())
                .viralityScore(10.0)
                .trendPhase(TrendPhase.STABLE)
                .status(MemeStatus.ACTIVE)
                .tags(tags)
                .build();

            Meme saved = memeRepository.save(meme);
            snapshotRepository.save(MemeViralitySnapshot.builder()
                .meme(saved)
                .viralityScore(saved.getViralityScore())
                .velocity(0.0)
                .syntheticViews(0L)
                .syntheticReactions(0L)
                .phase(saved.getTrendPhase())
                .build());

            var response = memeMapper.toResponse(saved);
            MemeListingPolicy policy = listingPolicy != null ? listingPolicy : MemeListingPolicy.allowAll();
            policy.publishCreated(response, applicationEventPublisher, initialPriceMinor);
            policy.publishListedIfEligible(saved, response, applicationEventPublisher, initialPriceMinor);
            return true;
        } catch (RuntimeException ex) {
            storageService.deleteQuietly(stored.relativePath());
            throw ex;
        }
    }
}
