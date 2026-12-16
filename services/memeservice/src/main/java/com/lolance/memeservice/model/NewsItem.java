package com.lolance.memeservice.model;

import com.lolance.memeservice.model.enums.NewsType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "news_items")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NewsItem {

    @Id
    @Column(name = "news_id", nullable = false)
    private UUID newsId;

    @Column(name = "external_meme_id", length = 255)
    private String externalMemeId;

    @Column(name = "meme_id")
    private UUID memeId;

    @Column(name = "ticker", length = 16)
    private String ticker;

    @Enumerated(EnumType.STRING)
    @Column(name = "news_type", nullable = false, length = 32)
    private NewsType newsType;

    @Column(name = "headline", nullable = false, columnDefinition = "TEXT")
    private String headline;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "published_at", nullable = false)
    private Instant publishedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Builder
    private NewsItem(
        UUID newsId,
        String externalMemeId,
        UUID memeId,
        String ticker,
        NewsType newsType,
        String headline,
        String description,
        Instant publishedAt
    ) {
        this.newsId = newsId;
        this.externalMemeId = externalMemeId;
        this.memeId = memeId;
        this.ticker = ticker;
        this.newsType = newsType;
        this.headline = headline;
        this.description = description;
        this.publishedAt = publishedAt != null ? publishedAt : Instant.now();
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
        if (this.publishedAt == null) {
            this.publishedAt = this.createdAt;
        }
    }
}
