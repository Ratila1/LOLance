package com.lolance.memeservice.model;

import com.lolance.memeservice.model.enums.TrendPhase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "meme_virality_snapshots")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemeViralitySnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "meme_id", nullable = false, updatable = false)
    private Meme meme;

    @Column(name = "virality_score", nullable = false)
    private double viralityScore;

    @Column(name = "velocity", nullable = false)
    private double velocity;

    @Column(name = "synthetic_views", nullable = false)
    private long syntheticViews;

    @Column(name = "synthetic_reactions", nullable = false)
    private long syntheticReactions;

    @Enumerated(EnumType.STRING)
    @Column(name = "phase", nullable = false, length = 32)
    private TrendPhase phase;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    @Builder
    private MemeViralitySnapshot(
        Meme meme,
        double viralityScore,
        double velocity,
        long syntheticViews,
        long syntheticReactions,
        TrendPhase phase,
        Instant recordedAt
    ) {
        this.meme = meme;
        this.viralityScore = viralityScore;
        this.velocity = velocity;
        this.syntheticViews = syntheticViews;
        this.syntheticReactions = syntheticReactions;
        this.phase = phase;
        this.recordedAt = recordedAt;
    }

    @PrePersist
    void onCreate() {
        if (this.recordedAt == null) {
            this.recordedAt = Instant.now();
        }
    }
}
