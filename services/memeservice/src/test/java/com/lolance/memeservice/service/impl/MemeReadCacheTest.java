package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.dto.MemeDetailResponse;
import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class MemeReadCacheTest {

    @Test
    void cachesFeedAndDetailUntilInvalidated() {
        MemeReadCache cache = new MemeReadCache(true, 5_000L);
        AtomicInteger feedLoads = new AtomicInteger();
        AtomicInteger detailLoads = new AtomicInteger();

        PageRequest pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "viralityScore"));
        UUID memeId = UUID.randomUUID();
        MemeResponse meme = sampleMeme(memeId);
        Page<MemeResponse> page = new PageImpl<>(List.of(meme), pageable, 1);
        MemeDetailResponse detail = new MemeDetailResponse(meme, List.of());

        cache.getOrLoadFeed(Set.of("cats"), pageable, () -> {
            feedLoads.incrementAndGet();
            return page;
        });
        cache.getOrLoadFeed(Set.of("cats"), pageable, () -> {
            feedLoads.incrementAndGet();
            return page;
        });
        assertThat(feedLoads.get()).isEqualTo(1);

        cache.getOrLoadDetail(memeId, 20, () -> {
            detailLoads.incrementAndGet();
            return detail;
        });
        cache.getOrLoadDetail(memeId, 20, () -> {
            detailLoads.incrementAndGet();
            return detail;
        });
        assertThat(detailLoads.get()).isEqualTo(1);

        cache.invalidateMeme(memeId);

        cache.getOrLoadFeed(Set.of("cats"), pageable, () -> {
            feedLoads.incrementAndGet();
            return page;
        });
        cache.getOrLoadDetail(memeId, 20, () -> {
            detailLoads.incrementAndGet();
            return detail;
        });
        assertThat(feedLoads.get()).isEqualTo(2);
        assertThat(detailLoads.get()).isEqualTo(2);
    }

    @Test
    void bypassesCacheWhenDisabled() {
        MemeReadCache cache = MemeReadCache.disabled();
        AtomicInteger loads = new AtomicInteger();
        PageRequest pageable = PageRequest.of(0, 20);
        Page<MemeResponse> page = new PageImpl<>(List.of(), pageable, 0);

        cache.getOrLoadFeed(Set.of(), pageable, () -> {
            loads.incrementAndGet();
            return page;
        });
        cache.getOrLoadFeed(Set.of(), pageable, () -> {
            loads.incrementAndGet();
            return page;
        });

        assertThat(loads.get()).isEqualTo(2);
    }

    private static MemeResponse sampleMeme(UUID id) {
        return new MemeResponse(
            id,
            "CAT",
            "Cat Meme",
            null,
            "/api/v1/memes/" + id + "/image",
            "image/webp",
            100L,
            MemeSource.MANUAL,
            null,
            50.0,
            TrendPhase.RISING,
            MemeStatus.ACTIVE,
            10L,
            5L,
            1L,
            50.0,
            ForecastDirection.UP,
            Set.of("cats"),
            Instant.now(),
            Instant.now()
        );
    }
}
