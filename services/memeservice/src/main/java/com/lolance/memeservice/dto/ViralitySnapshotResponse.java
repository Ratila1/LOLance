package com.lolance.memeservice.dto;

import com.lolance.memeservice.model.enums.TrendPhase;

import java.time.Instant;

public record ViralitySnapshotResponse(
    Long id,
    double viralityScore,
    double velocity,
    long syntheticViews,
    long syntheticReactions,
    TrendPhase phase,
    Instant recordedAt
) {
}
