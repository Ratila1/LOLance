package com.idfinance.bff.meme.dto.meme;

import com.idfinance.bff.core.domain.TrendPhase;

public record ViralitySnapshotDto(
        Long id,
        double viralityScore,
        double velocity,
        long syntheticViews,
        long syntheticReactions,
        TrendPhase phase,
        String recordedAt
) {
}
