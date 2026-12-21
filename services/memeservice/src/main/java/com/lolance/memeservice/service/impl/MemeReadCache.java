package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.dto.MemeDetailResponse;
import com.lolance.memeservice.dto.MemeResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Short-TTL in-memory cache for hot read paths ({@code getMemes}, {@code getMemeDetail})
 * to sustain high read RPS without saturating PostgreSQL.
 */
@Component
public class MemeReadCache {

    private static final int MAX_ENTRIES = 1000;

    private final boolean enabled;
    private final long ttlMillis;
    private final ConcurrentHashMap<FeedKey, CacheEntry<Page<MemeResponse>>> feedCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<DetailKey, CacheEntry<MemeDetailResponse>> detailCache = new ConcurrentHashMap<>();

    @Autowired
    public MemeReadCache(
        @Value("${meme.read-cache.enabled:true}") boolean enabled,
        @Value("${meme.read-cache.ttl-ms:5000}") long ttlMillis
    ) {
        this.enabled = enabled;
        this.ttlMillis = Math.max(0L, ttlMillis);
    }

    public static MemeReadCache disabled() {
        return new MemeReadCache(false, 0L);
    }

    public Page<MemeResponse> getOrLoadFeed(
        Set<String> tags,
        Pageable pageable,
        Supplier<Page<MemeResponse>> loader
    ) {
        if (!enabled || ttlMillis == 0L) {
            return loader.get();
        }
        FeedKey key = new FeedKey(
            tags == null || tags.isEmpty() ? List.of() : tags.stream().sorted().toList(),
            pageable.getPageNumber(),
            pageable.getPageSize(),
            pageable.getSort().toString()
        );
        return getOrLoad(feedCache, key, loader);
    }

    public MemeDetailResponse getOrLoadDetail(
        UUID id,
        int historyLimit,
        Supplier<MemeDetailResponse> loader
    ) {
        if (!enabled || ttlMillis == 0L) {
            return loader.get();
        }
        return getOrLoad(detailCache, new DetailKey(id, historyLimit), loader);
    }

    public void invalidateMeme(UUID memeId) {
        if (!enabled) {
            return;
        }
        feedCache.clear();
        if (memeId != null) {
            detailCache.keySet().removeIf(key -> key.id().equals(memeId));
        }
    }

    public void invalidateAll() {
        feedCache.clear();
        detailCache.clear();
    }

    private <K, V> V getOrLoad(
        Map<K, CacheEntry<V>> cache,
        K key,
        Supplier<V> loader
    ) {
        long now = System.currentTimeMillis();
        CacheEntry<V> existing = cache.get(key);
        if (existing != null && existing.expiresAt() > now) {
            return existing.value();
        }

        V loaded = loader.get();
        if (cache.size() >= MAX_ENTRIES) {
            cache.clear();
        }
        cache.put(key, new CacheEntry<>(loaded, now + ttlMillis));
        return loaded;
    }

    private record FeedKey(List<String> tags, int page, int size, String sort) {
    }

    private record DetailKey(UUID id, int historyLimit) {
    }

    private record CacheEntry<V>(V value, long expiresAt) {
    }
}
