package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.MemeViralitySnapshot;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeViralitySnapshotRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ViralityServiceImplTest {

    @Mock
    private MemeRepository memeRepository;

    @Mock
    private MemeViralitySnapshotRepository snapshotRepository;

    @InjectMocks
    private ViralityServiceImpl viralityService;

    @Test
    void updateViralityTick_updatesAnalyticsAndForecastAndSavesSnapshot() {
        Meme meme = Meme.builder()
            .ticker("CAPY")
            .title("Capybara")
            .imagePath("capy.webp")
            .contentType("image/webp")
            .source(MemeSource.STARTER)
            .viralityScore(20.0)
            .trendPhase(TrendPhase.RISING)
            .status(MemeStatus.ACTIVE)
            .build();
        meme.recordReactions(100L, 10L, 2L);

        when(memeRepository.findAllByStatus(MemeStatus.ACTIVE)).thenReturn(List.of(meme));

        viralityService.updateViralityTick();

        assertThat(meme.getViewsCount()).isGreaterThan(100L);
        assertThat(meme.getLikesCount()).isGreaterThan(10L);
        assertThat(meme.getViralityScore()).isBetween(1.0, 100.0);
        assertThat(meme.getForecastScore()).isBetween(1.0, 100.0);
        assertThat(meme.getForecastDirection()).isNotNull();
        verify(snapshotRepository).saveAll(anyList());
    }

    @Test
    void updateViralityTick_clampsViralityScoreAt100() {
        Meme meme = Meme.builder()
            .ticker("PEAK")
            .title("Peak Meme")
            .imagePath("peak.webp")
            .contentType("image/webp")
            .source(MemeSource.STARTER)
            .viralityScore(99.5)
            .trendPhase(TrendPhase.RISING)
            .status(MemeStatus.ACTIVE)
            .build();

        when(memeRepository.findAllByStatus(MemeStatus.ACTIVE)).thenReturn(List.of(meme));

        viralityService.updateViralityTick();

        assertThat(meme.getViralityScore()).isBetween(1.0, 99.9);
        assertThat(meme.getForecastScore()).isBetween(1.0, 99.9);
        verify(snapshotRepository).saveAll(anyList());
    }

    @Test
    void updateViralityTick_differentiatesMemesByRelativeEngagement() {
        Meme topMeme = Meme.builder()
            .ticker("TOP")
            .title("Top Meme")
            .imagePath("top.webp")
            .contentType("image/webp")
            .source(MemeSource.STARTER)
            .viralityScore(100.0)
            .trendPhase(TrendPhase.PEAK)
            .status(MemeStatus.ACTIVE)
            .build();
        topMeme.recordReactions(80_000L, 8_000L, 1_200L);

        Meme lowerMeme = Meme.builder()
            .ticker("LOW")
            .title("Lower Meme")
            .imagePath("low.webp")
            .contentType("image/webp")
            .source(MemeSource.STARTER)
            .viralityScore(100.0)
            .trendPhase(TrendPhase.STABLE)
            .status(MemeStatus.ACTIVE)
            .build();
        lowerMeme.recordReactions(20_000L, 2_000L, 200L);

        when(memeRepository.findAllByStatus(MemeStatus.ACTIVE)).thenReturn(List.of(topMeme, lowerMeme));

        viralityService.updateViralityTick();

        assertThat(topMeme.getViralityScore()).isLessThan(100.0);
        assertThat(lowerMeme.getViralityScore()).isLessThan(topMeme.getViralityScore());
        verify(snapshotRepository).saveAll(anyList());
    }
}
