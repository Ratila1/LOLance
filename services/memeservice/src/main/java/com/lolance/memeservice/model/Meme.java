package com.lolance.memeservice.model;

import com.lolance.memeservice.model.enums.DelistReason;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "memes")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Meme {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "ticker", nullable = false, unique = true, length = 16)
    private String ticker;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "image_path", nullable = false, length = 512)
    private String imagePath;

    @Column(name = "content_type", nullable = false, length = 64)
    private String contentType;

    @Column(name = "file_size_bytes")
    private Long fileSizeBytes;

    @Column(name = "phash", length = 64)
    private String phash;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 32)
    private MemeSource source;

    @Column(name = "source_channel", length = 64)
    private String sourceChannel;

    @Column(name = "external_id", length = 255)
    private String externalId;

    @Column(name = "virality_score", nullable = false)
    private double viralityScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "trend_phase", nullable = false, length = 32)
    private TrendPhase trendPhase;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private MemeStatus status;

    @Column(name = "views_count", nullable = false)
    private long viewsCount;

    @Column(name = "likes_count", nullable = false)
    private long likesCount;

    @Column(name = "reposts_count", nullable = false)
    private long repostsCount;

    @Column(name = "comments_count", nullable = false)
    private long commentsCount;

    @Column(name = "forecast_score", nullable = false)
    private double forecastScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "forecast_direction", nullable = false, length = 16)
    private ForecastDirection forecastDirection;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
        name = "meme_tags",
        joinColumns = @JoinColumn(name = "meme_id"),
        inverseJoinColumns = @JoinColumn(name = "tag_id")
    )
    private Set<Tag> tags = new HashSet<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "delisted_at")
    private Instant delistedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "delist_reason", length = 32)
    private DelistReason delistReason;

    @Builder
    private Meme(
        String ticker,
        String title,
        String description,
        String imagePath,
        String contentType,
        Long fileSizeBytes,
        String phash,
        MemeSource source,
        String sourceChannel,
        String externalId,
        double viralityScore,
        TrendPhase trendPhase,
        MemeStatus status,
        Set<Tag> tags
    ) {
        this.ticker = ticker;
        this.title = title;
        this.description = description;
        this.imagePath = imagePath;
        this.contentType = contentType;
        this.fileSizeBytes = fileSizeBytes;
        this.phash = phash;
        this.source = source;
        this.sourceChannel = sourceChannel;
        this.externalId = externalId;
        this.viralityScore = viralityScore;
        this.trendPhase = trendPhase != null ? trendPhase : TrendPhase.STABLE;
        this.status = status != null ? status : MemeStatus.ACTIVE;
        this.forecastScore = viralityScore > 0 ? viralityScore : 10.0;
        this.forecastDirection = ForecastDirection.STABLE;
        if (tags != null) {
            this.tags = new HashSet<>(tags);
        }
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.trendPhase == null) {
            this.trendPhase = TrendPhase.STABLE;
        }
        if (this.status == null) {
            this.status = MemeStatus.ACTIVE;
        }
        if (this.forecastDirection == null) {
            this.forecastDirection = ForecastDirection.STABLE;
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public void updateVirality(double viralityScore, TrendPhase trendPhase) {
        this.viralityScore = viralityScore;
        this.trendPhase = trendPhase;
    }

    public void recordAnalyticsTick(
        long addedViews,
        long addedLikes,
        long addedReposts,
        long addedComments,
        double viralityScore,
        TrendPhase trendPhase,
        double forecastScore,
        ForecastDirection forecastDirection
    ) {
        this.viewsCount += Math.max(0L, addedViews);
        this.likesCount += Math.max(0L, addedLikes);
        this.repostsCount += Math.max(0L, addedReposts);
        this.commentsCount += Math.max(0L, addedComments);
        this.viralityScore = viralityScore;
        this.trendPhase = trendPhase;
        this.forecastScore = forecastScore;
        this.forecastDirection = forecastDirection;
    }

    public void recordReactions(long addedViews, long addedLikes, long addedReposts) {
        this.viewsCount += Math.max(0L, addedViews);
        this.likesCount += Math.max(0L, addedLikes);
        this.repostsCount += Math.max(0L, addedReposts);
    }

    public void incrementCommentsCount() {
        this.commentsCount += 1L;
    }

    public void addTag(Tag tag) {
        this.tags.add(tag);
    }

    public void archive() {
        delist(DelistReason.MANUAL);
    }

    public void delist(DelistReason reason) {
        this.status = MemeStatus.ARCHIVED;
        this.delistedAt = Instant.now();
        this.delistReason = reason;
    }
}
