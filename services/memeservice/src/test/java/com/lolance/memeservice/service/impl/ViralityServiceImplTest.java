package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.MemeViralitySnapshot;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.repository.MemeCommentRepository;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeViralitySnapshotRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ViralityServiceImplTest {

    @Mock
    private MemeRepository memeRepository;

    @Mock
    private MemeViralitySnapshotRepository snapshotRepository;

    @Mock
    private MemeCommentRepository commentRepository;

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

        when(memeRepository.findAllByStatus(MemeStatus.ACTIVE)).thenReturn(List.of(meme));
        when(snapshotRepository.findTopByMemeIdOrderByRecordedAtDesc(any())).thenReturn(Optional.empty());

        viralityService.updateViralityTick();

        assertThat(meme.getViewsCount()).isGreaterThan(0L);
        assertThat(meme.getLikesCount()).isGreaterThan(0L);
        assertThat(meme.getForecastScore()).isBetween(1.0, 100.0);
        assertThat(meme.getForecastDirection()).isNotNull();
        verify(snapshotRepository).save(any(MemeViralitySnapshot.class));
    }
}
