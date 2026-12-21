package com.lolance.memeservice.integration.exchange;

import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.event.MemeExchangePublishRequested;
import com.lolance.memeservice.event.MemeListed;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class MemeListingPolicyTest {

    @Test
    void rejectsMemesBelowLikesOrViralityThreshold() {
        MemeListingPolicy policy = new MemeListingPolicy(20_000L, 40.0);

        Meme lowLikes = meme(MemeStatus.ACTIVE, 19_999L, 80.0);
        Meme lowVirality = meme(MemeStatus.ACTIVE, 25_000L, 39.9);
        Meme archived = meme(MemeStatus.ARCHIVED, 50_000L, 90.0);
        Meme eligible = meme(MemeStatus.ACTIVE, 20_000L, 40.0);

        assertThat(policy.isEligible(lowLikes)).isFalse();
        assertThat(policy.isEligible(lowVirality)).isFalse();
        assertThat(policy.isEligible(archived)).isFalse();
        assertThat(policy.isEligible(eligible)).isTrue();
    }

    @Test
    void publishesMemeListedOnlyWhenEligible() {
        MemeListingPolicy policy = new MemeListingPolicy(20_000L, 0.0);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        Meme below = meme(MemeStatus.ACTIVE, 100L, 15.0);
        Meme above = meme(MemeStatus.ACTIVE, 20_000L, 15.0);

        policy.publishListedIfEligible(below, response("LOW"), publisher, 1000L);
        verify(publisher, never()).publishEvent(any());

        policy.publishListedIfEligible(above, response("HIGH"), publisher, 1000L);
        verify(publisher).publishEvent(any(MemeExchangePublishRequested.class));

        policy.publishCreated(response("LOW"), publisher, 1000L);
        verify(publisher).publishEvent(any(MemeListed.class));
    }

    private static Meme meme(MemeStatus status, long likes, double viralityScore) {
        Meme meme = Meme.builder()
            .ticker("TEST")
            .title("Test Meme")
            .imagePath("img/test.webp")
            .contentType("image/webp")
            .fileSizeBytes(100L)
            .source(MemeSource.MANUAL)
            .viralityScore(viralityScore)
            .trendPhase(TrendPhase.RISING)
            .status(status)
            .build();
        meme.recordReactions(0L, likes, 0L);
        return meme;
    }

    private static MemeResponse response(String ticker) {
        return new MemeResponse(
            UUID.randomUUID(),
            ticker,
            "Meme " + ticker,
            null,
            "/api/v1/memes/" + ticker + "/image",
            "image/webp",
            100L,
            MemeSource.MANUAL,
            null,
            50.0,
            TrendPhase.RISING,
            MemeStatus.ACTIVE,
            0L,
            20_000L,
            0L,
            50.0,
            ForecastDirection.UP,
            Set.of("test"),
            Instant.now(),
            Instant.now()
        );
    }
}
