package com.lolance.memeservice.service.impl;

import io.lolance.contracts.events.MemeDelisted;
import io.lolance.contracts.events.MemeListed;
import io.lolance.contracts.events.HypeEvent.ReactionType;
import com.lolance.memeservice.exception.MemeDelistedException;
import com.lolance.memeservice.exception.MemeNotFoundException;
import com.lolance.memeservice.integration.exchange.MemeListingPolicy;
import com.lolance.memeservice.mapper.MemeMapper;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeRepository.MemeReactionRef;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Buffers high-throughput reaction events in memory, caches meme status,
 * and flushes aggregated deltas to PostgreSQL in periodic atomic batches.
 */
@Slf4j
@Service
public class ReactionBufferService {

    private static final class ReactionAccumulator {
        private final LongAdder views = new LongAdder();
        private final LongAdder likes = new LongAdder();
        private final LongAdder reposts = new LongAdder();

        void add(ReactionType type, long count) {
            switch (type) {
                case VIEW -> views.add(count);
                case LIKE -> likes.add(count);
                case REPOST -> reposts.add(count);
            }
        }
    }

    private record PendingDelta(UUID memeId, long views, long likes, long reposts) {
    }

    private final MemeRepository memeRepository;
    private final TransactionTemplate transactionTemplate;
    private final ConcurrentHashMap<UUID, MemeReactionRef> byIdCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, MemeReactionRef> byTickerCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ReactionAccumulator> buffer = new ConcurrentHashMap<>();
    private final Set<UUID> publishedToExchange = ConcurrentHashMap.newKeySet();

    @Autowired(required = false)
    private MemeListingPolicy listingPolicy;
    @Autowired(required = false)
    private MemeMapper memeMapper;
    @Autowired(required = false)
    private ApplicationEventPublisher applicationEventPublisher;
    @Value("${meme.listing.initial-price-minor:1000}")
    private long initialPriceMinor = MemeListed.DEFAULT_INITIAL_PRICE_MINOR;

    public ReactionBufferService(MemeRepository memeRepository, PlatformTransactionManager transactionManager) {
        this.memeRepository = memeRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public MemeReactionRef enqueueReaction(String idOrTicker, ReactionType type, long count) {
        MemeReactionRef ref = resolveRef(idOrTicker);
        if (ref.status() == MemeStatus.ARCHIVED) {
            throw new MemeDelistedException(ref.ticker());
        }
        buffer.computeIfAbsent(ref.id(), ignored -> new ReactionAccumulator()).add(type, count);
        return ref;
    }

    @Scheduled(fixedDelayString = "${meme.reactions.flush-delay-ms:1000}")
    @PreDestroy
    public void flush() {
        if (buffer.isEmpty()) {
            return;
        }
        List<PendingDelta> batch = drainBuffer();
        if (batch.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                for (PendingDelta delta : batch) {
                    double boost = ViralityFormula.rawBoost(delta.views(), delta.likes(), delta.reposts());
                    double forecastBoost = ViralityFormula.bufferedForecastBoost(boost);
                    memeRepository.applyReactionDelta(
                        delta.memeId(),
                        delta.views(),
                        delta.likes(),
                        delta.reposts(),
                        boost,
                        forecastBoost,
                        now
                    );
                }
                publishNewlyEligibleMemes(batch);
            });
        } catch (RuntimeException ex) {
            restoreBatch(batch);
            log.warn("Failed to flush reactions for {} memes; restored deltas to buffer", batch.size(), ex);
            throw ex;
        }
        log.debug("Flushed aggregated reactions for {} memes", batch.size());
    }

    private void restoreBatch(List<PendingDelta> batch) {
        for (PendingDelta delta : batch) {
            ReactionAccumulator acc = buffer.computeIfAbsent(delta.memeId(), ignored -> new ReactionAccumulator());
            if (delta.views() > 0) {
                acc.views.add(delta.views());
            }
            if (delta.likes() > 0) {
                acc.likes.add(delta.likes());
            }
            if (delta.reposts() > 0) {
                acc.reposts.add(delta.reposts());
            }
        }
    }

    private void publishNewlyEligibleMemes(List<PendingDelta> batch) {
        if (listingPolicy == null || memeMapper == null || applicationEventPublisher == null) {
            return;
        }
        List<UUID> newlyPublishedIds = new ArrayList<>();
        for (PendingDelta delta : batch) {
            if (delta.likes() <= 0 || publishedToExchange.contains(delta.memeId())) {
                continue;
            }
            memeRepository.findWithTagsById(delta.memeId()).ifPresent(meme -> {
                if (listingPolicy.isEligible(meme)) {
                    listingPolicy.publishListed(
                        memeMapper.toResponse(meme),
                        applicationEventPublisher,
                        initialPriceMinor
                    );
                    newlyPublishedIds.add(meme.getId());
                }
            });
        }
        if (newlyPublishedIds.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publishedToExchange.addAll(newlyPublishedIds);
                }
            });
        } else {
            publishedToExchange.addAll(newlyPublishedIds);
        }
    }

    @EventListener
    public void onMemeListed(MemeListed event) {
        cacheRef(new MemeReactionRef(event.memeId(), event.ticker(), MemeStatus.ACTIVE));
    }

    @EventListener
    public void onMemeDelisted(MemeDelisted event) {
        cacheRef(new MemeReactionRef(event.memeId(), event.ticker(), MemeStatus.ARCHIVED));
    }

    public void clear() {
        buffer.clear();
        byIdCache.clear();
        byTickerCache.clear();
        publishedToExchange.clear();
    }

    private List<PendingDelta> drainBuffer() {
        List<PendingDelta> batch = new ArrayList<>();
        buffer.forEach((memeId, acc) -> {
            long views = acc.views.sumThenReset();
            long likes = acc.likes.sumThenReset();
            long reposts = acc.reposts.sumThenReset();
            if (views > 0 || likes > 0 || reposts > 0) {
                batch.add(new PendingDelta(memeId, views, likes, reposts));
            }
        });
        return batch;
    }

    private MemeReactionRef resolveRef(String idOrTicker) {
        if (idOrTicker == null || idOrTicker.isBlank()) {
            throw new IllegalArgumentException("Meme id or ticker must not be blank");
        }
        String trimmed = idOrTicker.trim();
        try {
            UUID id = UUID.fromString(trimmed);
            MemeReactionRef cached = byIdCache.get(id);
            if (cached != null) {
                return cached;
            }
            MemeReactionRef loaded = memeRepository.findReactionRefById(id)
                .orElseThrow(() -> new MemeNotFoundException(id));
            cacheRef(loaded);
            return loaded;
        } catch (IllegalArgumentException ignored) {
            String ticker = trimmed.toUpperCase(Locale.ROOT);
            MemeReactionRef cached = byTickerCache.get(ticker);
            if (cached != null) {
                return cached;
            }
            MemeReactionRef loaded = memeRepository.findReactionRefByTicker(ticker)
                .orElseThrow(() -> new MemeNotFoundException(ticker));
            cacheRef(loaded);
            return loaded;
        }
    }

    private void cacheRef(MemeReactionRef ref) {
        byIdCache.put(ref.id(), ref);
        byTickerCache.put(ref.ticker().toUpperCase(Locale.ROOT), ref);
    }
}
