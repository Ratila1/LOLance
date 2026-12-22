package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.MemeViralitySnapshot;
import com.lolance.memeservice.model.Tag;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.dto.CreateMemeRequest;
import com.lolance.memeservice.dto.IngestedMemeDto;
import com.lolance.memeservice.dto.MemeAnalyticsResponse;
import com.lolance.memeservice.dto.MemeDetailResponse;
import com.lolance.memeservice.dto.MemeReactionRequest;
import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.dto.NewsResponse;
import com.lolance.memeservice.dto.SpecReactionRequest;
import com.lolance.memeservice.dto.ViralitySnapshotResponse;
import io.lolance.contracts.events.HypeEvent;
import io.lolance.contracts.events.MemeDelisted;
import io.lolance.contracts.events.MemeListed;
import com.lolance.memeservice.event.MemeReacted;
import io.lolance.contracts.events.HypeEvent.ReactionType;
import com.lolance.memeservice.exception.DuplicateMemeException;
import com.lolance.memeservice.exception.MemeDelistedException;
import com.lolance.memeservice.exception.MemeNotFoundException;
import com.lolance.memeservice.integration.exchange.MemeListingPolicy;
import com.lolance.memeservice.mapper.MemeMapper;
import com.lolance.memeservice.model.NewsItem;
import com.lolance.memeservice.model.enums.DelistReason;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeRepository.MemeReactionRef;
import com.lolance.memeservice.repository.MemeViralitySnapshotRepository;
import com.lolance.memeservice.repository.NewsItemRepository;
import com.lolance.memeservice.service.MemeService;
import com.lolance.memeservice.service.MemeStorageService;
import com.lolance.memeservice.service.TagService;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MemeServiceImpl implements MemeService {

    private final MemeRepository memeRepository;
    private final MemeViralitySnapshotRepository snapshotRepository;
    private final NewsItemRepository newsItemRepository;
    private final TagService tagService;
    private final MemeStorageService storageService;
    private final MemeMapper memeMapper;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final ReactionBufferService reactionBufferService;
    private final MemeListingPolicy listingPolicy;
    private final MemeReadCache readCache;

    @Value("${meme.listing.initial-price-minor:1000}")
    private long initialPriceMinor = MemeListed.DEFAULT_INITIAL_PRICE_MINOR;

    @Value("${meme.dedup.max-hamming-distance:8}")
    private int maxPhashHammingDistance = 8;

    @Override
    @Transactional(readOnly = true)
    public Page<MemeResponse> getMemes(Set<String> tags, Pageable pageable) {
        Set<String> normalized = (tags == null || tags.isEmpty()) ? Set.of() : normalizeTags(tags);
        return readCache.getOrLoadFeed(normalized, pageable, () -> {
            Page<Meme> page = normalized.isEmpty()
                ? memeRepository.findByStatus(MemeStatus.ACTIVE, pageable)
                : memeRepository.findDistinctByStatusAndTags_NameIn(MemeStatus.ACTIVE, normalized, pageable);
            return toResponsePageWithTags(page);
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Page<MemeResponse> searchMemes(String query, Set<String> tags, Instant from, Instant to, Pageable pageable) {
        Specification<Meme> spec = (root, cq, cb) -> {
            if (cq != null) {
                cq.distinct(true);
            }
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("status"), MemeStatus.ACTIVE));

            if (query != null && !query.isBlank()) {
                String pattern = "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                    cb.like(cb.lower(root.get("title")), pattern),
                    cb.like(cb.lower(root.get("ticker")), pattern),
                    cb.like(cb.lower(cb.coalesce(root.get("description"), "")), pattern)
                ));
            }
            if (tags != null && !tags.isEmpty()) {
                Join<Meme, Tag> tagJoin = root.join("tags");
                predicates.add(tagJoin.get("name").in(normalizeTags(tags)));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return toResponsePageWithTags(memeRepository.findAll(spec, pageable));
    }

    private Page<MemeResponse> toResponsePageWithTags(Page<Meme> page) {
        if (page.isEmpty()) {
            return page.map(memeMapper::toResponse);
        }
        List<UUID> ids = page.getContent().stream()
            .map(Meme::getId)
            .toList();
        Map<UUID, Meme> byId = memeRepository.findWithTagsByIdIn(ids).stream()
            .collect(Collectors.toMap(Meme::getId, Function.identity()));
        return page.map(meme -> memeMapper.toResponse(byId.getOrDefault(meme.getId(), meme)));
    }

    @Override
    @Transactional(readOnly = true)
    public MemeResponse getMeme(UUID id) {
        Meme meme = findByIdOrThrow(id);
        return memeMapper.toResponse(meme);
    }

    @Override
    @Transactional(readOnly = true)
    public MemeDetailResponse getMemeDetail(UUID id, int historyLimit) {
        return readCache.getOrLoadDetail(id, historyLimit, () -> {
            Meme meme = findByIdOrThrow(id);
            List<MemeViralitySnapshot> snapshots = snapshotRepository
                .findByMemeIdOrderByRecordedAtDesc(id, PageRequest.of(0, historyLimit));
            return memeMapper.toDetailResponse(meme, snapshots);
        });
    }

    @Override
    @Transactional(readOnly = true)
    public MemeAnalyticsResponse getMemeAnalytics(UUID id, int historyLimit) {
        Meme meme = findByIdOrThrow(id);
        List<MemeViralitySnapshot> snapshots = snapshotRepository
            .findByMemeIdOrderByRecordedAtDesc(id, PageRequest.of(0, historyLimit));
        return memeMapper.toAnalyticsResponse(meme, snapshots);
    }

    @Override
    @Transactional
    public MemeAnalyticsResponse recordReactions(UUID id, MemeReactionRequest request) {
        Meme meme = findByIdOrThrow(id);
        if (meme.getStatus() == MemeStatus.ARCHIVED) {
            throw new MemeDelistedException(meme.getTicker());
        }
        boolean wasEligible = listingPolicy.isEligible(meme);
        applyReactions(meme, request.views(), request.likes(), request.reposts());
        applicationEventPublisher.publishEvent(new MemeReacted(
            meme.getId(), meme.getTicker(), request.views(), request.likes(), request.reposts(), "api"));

        if (!wasEligible && listingPolicy.isEligible(meme)) {
            listingPolicy.publishListed(memeMapper.toResponse(meme), applicationEventPublisher, initialPriceMinor);
        }
        readCache.invalidateMeme(id);

        List<MemeViralitySnapshot> snapshots = snapshotRepository
            .findByMemeIdOrderByRecordedAtDesc(id, PageRequest.of(0, 20));
        return memeMapper.toAnalyticsResponse(meme, snapshots);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ViralitySnapshotResponse> getViralityHistory(UUID id, int limit) {
        if (!memeRepository.existsById(id)) {
            throw new MemeNotFoundException(id);
        }
        List<MemeViralitySnapshot> snapshots = snapshotRepository
            .findByMemeIdOrderByRecordedAtDesc(id, PageRequest.of(0, limit));
        return memeMapper.toSnapshotResponses(snapshots);
    }

    @Override
    @Transactional(readOnly = true)
    public MemeImageData getMemeImage(UUID id) {
        Meme meme = memeRepository.findById(id)
            .orElseThrow(() -> new MemeNotFoundException(id));
        Resource resource = storageService.loadAsResource(meme.getImagePath());
        return new MemeImageData(resource, meme.getContentType());
    }

    @Override
    @Transactional
    public MemeResponse createMeme(CreateMemeRequest request) {
        String ticker = request.ticker().trim().toUpperCase(Locale.ROOT);
        if (!ticker.matches("[A-Z0-9][A-Z0-9-]{1,15}")) {
            throw new IllegalArgumentException("Invalid ticker format");
        }
        if (memeRepository.findByTicker(ticker).isPresent()) {
            throw new DuplicateMemeException("Meme with ticker already exists: " + ticker);
        }
        String normalizedContentType = MemeStorageSupport.normalizeContentType(request.contentType());
        String normalizedPhash = PhashUtils.normalize(request.phash());
        ensureUniquePhash(normalizedPhash);

        String imagePath = request.imagePath();
        String storedPath = null;
        Long fileSizeBytes = request.fileSizeBytes();
        if (request.imageBase64() != null && !request.imageBase64().isBlank()) {
            MemeStorageService.StoredImage stored = storageService.saveBase64(request.imageBase64(), normalizedContentType);
            imagePath = stored.relativePath();
            storedPath = imagePath;
            fileSizeBytes = stored.sizeBytes();
        }

        try {
            Set<Tag> tags = tagService.resolveTags(request.tags());
            Meme meme = Meme.builder()
                .ticker(ticker)
                .title(request.title().trim())
                .description(request.description())
                .imagePath(imagePath)
                .contentType(normalizedContentType)
                .fileSizeBytes(fileSizeBytes)
                .phash(normalizedPhash.isEmpty() ? null : normalizedPhash)
                .source(MemeSource.MANUAL)
                .viralityScore(10.0)
                .trendPhase(TrendPhase.STABLE)
                .status(MemeStatus.ACTIVE)
                .tags(tags)
                .build();

            Meme saved = memeRepository.save(meme);
            saveInitialSnapshot(saved);
            MemeResponse response = memeMapper.toResponse(saved);
            listingPolicy.publishCreated(response, applicationEventPublisher, initialPriceMinor);
            publishListedIfEligible(saved, response);
            readCache.invalidateMeme(saved.getId());
            return response;
        } catch (RuntimeException ex) {
            storageService.deleteQuietly(storedPath);
            throw ex;
        }
    }

    @Override
    @Transactional
    public MemeResponse ingestMeme(IngestedMemeDto dto) {
        String channel = dto.source().getChannelUsername();
        if (memeRepository.existsBySourceAndSourceChannelAndExternalId(dto.source(), channel, dto.externalId())) {
            throw new DuplicateMemeException("Meme already ingested for externalId: " + dto.externalId());
        }
        String normalizedContentType = MemeStorageSupport.normalizeContentType(dto.contentType());
        String normalizedPhash = PhashUtils.normalize(dto.phash());
        ensureUniquePhash(dto.phash());

        MemeStorageService.StoredImage stored = storageService.saveBase64(dto.imageBase64(), normalizedContentType);
        try {
            Set<String> tagNames = new HashSet<>();
            if (dto.tags() != null) {
                tagNames.addAll(dto.tags());
            }
            if (dto.source().getDefaultTag() != null) {
                tagNames.add(dto.source().getDefaultTag());
            }

            Meme meme = Meme.builder()
                .ticker(generateTicker(dto.source()))
                .title(dto.title().trim())
                .description(dto.description())
                .imagePath(stored.relativePath())
                .contentType(normalizedContentType)
                .fileSizeBytes(stored.sizeBytes())
                .phash(normalizedPhash.isEmpty() ? null : normalizedPhash)
                .source(dto.source())
                .sourceChannel(channel)
                .externalId(dto.externalId())
                .viralityScore(10.0)
                .trendPhase(TrendPhase.RISING)
                .status(MemeStatus.ACTIVE)
                .tags(tagService.resolveTags(tagNames))
                .build();

            Meme saved = memeRepository.save(meme);
            saveInitialSnapshot(saved);
            log.info("Ingested new meme ticker={} source={} externalId={}", saved.getTicker(), dto.source(), dto.externalId());
            MemeResponse response = memeMapper.toResponse(saved);
            listingPolicy.publishCreated(response, applicationEventPublisher, initialPriceMinor);
            publishListedIfEligible(saved, response);
            readCache.invalidateMeme(saved.getId());
            return response;
        } catch (RuntimeException ex) {
            storageService.deleteQuietly(stored.relativePath());
            throw ex;
        }
    }

    private void ensureUniquePhash(String rawPhash) {
        String normalized = PhashUtils.normalize(rawPhash);
        if (normalized.isEmpty()) {
            return;
        }
        if (memeRepository.existsByPhash(rawPhash) || (!normalized.equals(rawPhash) && memeRepository.existsByPhash(normalized))) {
            throw new DuplicateMemeException("Duplicate meme detected by phash: " + rawPhash);
        }
        if (maxPhashHammingDistance <= 0) {
            return;
        }
        for (String existing : memeRepository.findAllPhashes()) {
            int distance = PhashUtils.hammingDistance(normalized, existing);
            if (distance <= maxPhashHammingDistance) {
                throw new DuplicateMemeException(
                    "Duplicate meme detected by phash (distance=" + distance + ", max=" + maxPhashHammingDistance + "): " + rawPhash
                );
            }
        }
    }

    @Override
    @Transactional
    public void archiveMeme(UUID id) {
        Meme meme = findByIdOrThrow(id);
        delistInternal(meme, DelistReason.MANUAL);
    }

    @Override
    @Transactional(readOnly = true)
    public MemeResponse getMemeByIdOrTicker(String idOrTicker) {
        return memeMapper.toResponse(findByIdOrTicker(idOrTicker));
    }

    @Override
    @Transactional(readOnly = true)
    public List<MemeResponse> getMemesBatch(List<String> tickers) {
        if (tickers == null || tickers.isEmpty()) {
            return List.of();
        }
        if (tickers.size() > 100) {
            throw new IllegalArgumentException("tickers batch size must not exceed 100");
        }
        List<String> normalized = tickers.stream()
            .filter(t -> t != null && !t.isBlank())
            .map(t -> t.trim().toUpperCase(Locale.ROOT))
            .distinct()
            .toList();
        if (normalized.isEmpty()) {
            return List.of();
        }
        return memeRepository.findWithTagsByTickerIn(normalized).stream()
            .map(memeMapper::toResponse)
            .toList();
    }

    @Override
    @Transactional
    public void delistMeme(String idOrTicker) {
        Meme meme = findByIdOrTicker(idOrTicker);
        delistInternal(meme, DelistReason.MANUAL);
    }

    @Override
    public void publishReactionEvent(String idOrTicker, SpecReactionRequest request) {
        MemeReactionRef ref = reactionBufferService.enqueueReaction(idOrTicker, request.type(), request.count());

        String source = (request.source() != null && !request.source().isBlank())
            ? request.source().trim()
            : "api";
        applicationEventPublisher.publishEvent(HypeEvent.of(
            ref.id(),
            ref.ticker(),
            request.type(),
            request.count(),
            source
        ));
    }

    private void applyReactions(Meme meme, long views, long likes, long reposts) {
        meme.recordReactions(views, likes, reposts);

        double boost = ViralityFormula.rawBoost(views, likes, reposts);
        if (boost > 0) {
            double prevScore = meme.getViralityScore();
            double effectiveBoost = ViralityFormula.effectiveBoost(prevScore, boost);
            double nextScore = ViralityFormula.nextScore(prevScore, effectiveBoost);
            double velocity = ViralityFormula.round2(nextScore - prevScore);
            TrendPhase nextPhase = ViralityFormula.nextPhase(nextScore);
            double forecastScore = ViralityFormula.forecastScore(nextScore, effectiveBoost);
            meme.recordAnalyticsTick(0L, 0L, 0L, nextScore, nextPhase, forecastScore, ForecastDirection.UP);
            snapshotRepository.save(MemeViralitySnapshot.builder()
                .meme(meme)
                .viralityScore(nextScore)
                .velocity(velocity)
                .syntheticViews(meme.getViewsCount())
                .syntheticReactions(meme.getLikesCount() + meme.getRepostsCount())
                .phase(nextPhase)
                .build());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Page<NewsResponse> getNews(String ticker, Pageable pageable) {
        Page<NewsItem> page = (ticker == null || ticker.isBlank())
            ? newsItemRepository.findAllByOrderByPublishedAtDesc(pageable)
            : newsItemRepository.findByTickerOrderByPublishedAtDesc(ticker.trim().toUpperCase(Locale.ROOT), pageable);
        return page.map(item -> new NewsResponse(
            item.getNewsId(),
            item.getExternalMemeId(),
            item.getMemeId(),
            item.getTicker(),
            item.getNewsType(),
            item.getHeadline(),
            item.getDescription(),
            item.getPublishedAt()
        ));
    }

    private void delistInternal(Meme meme, DelistReason reason) {
        if (meme.getStatus() == MemeStatus.ARCHIVED) {
            return;
        }
        meme.delist(reason);
        readCache.invalidateMeme(meme.getId());
        applicationEventPublisher.publishEvent(MemeDelisted.of(meme.getId(), meme.getTicker(), io.lolance.contracts.events.MemeDelisted.DelistReason.valueOf(reason.name()), null));
    }

    private void publishListedIfEligible(Meme meme, MemeResponse response) {
        listingPolicy.publishListedIfEligible(meme, response, applicationEventPublisher, initialPriceMinor);
    }

    private Meme findByIdOrTicker(String idOrTicker) {
        if (idOrTicker == null || idOrTicker.isBlank()) {
            throw new IllegalArgumentException("Meme id or ticker must not be blank");
        }
        String trimmed = idOrTicker.trim();
        try {
            UUID id = UUID.fromString(trimmed);
            return memeRepository.findWithTagsById(id)
                .orElseThrow(() -> new MemeNotFoundException(id));
        } catch (IllegalArgumentException ignored) {
            String ticker = trimmed.toUpperCase(Locale.ROOT);
            return memeRepository.findWithTagsByTicker(ticker)
                .orElseThrow(() -> new MemeNotFoundException(ticker));
        }
    }

    private Meme findByIdOrThrow(UUID id) {
        return memeRepository.findWithTagsById(id)
            .orElseThrow(() -> new MemeNotFoundException(id));
    }

    private void saveInitialSnapshot(Meme meme) {
        MemeViralitySnapshot snapshot = MemeViralitySnapshot.builder()
            .meme(meme)
            .viralityScore(meme.getViralityScore())
            .velocity(0.0)
            .syntheticViews(100L)
            .syntheticReactions(10L)
            .phase(meme.getTrendPhase())
            .build();
        snapshotRepository.save(snapshot);
    }

    private String generateTicker(MemeSource source) {
        String prefix = switch (source) {
            case TELEGRAM_ITHUMOR -> "IT";
            case TELEGRAM_TWITT_OTA -> "TWT";
            case TELEGRAM_RETRA -> "RDT";
            case PINTEREST, STARTER -> "PIN";
            default -> "MEM";
        };
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        return prefix + "-" + suffix;
    }

    private Set<String> normalizeTags(Set<String> tags) {
        return tags.stream()
            .map(t -> t.trim().toLowerCase(Locale.ROOT))
            .collect(Collectors.toSet());
    }
}
