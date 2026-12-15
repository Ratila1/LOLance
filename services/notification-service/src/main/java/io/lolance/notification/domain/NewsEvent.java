package io.lolance.notification.domain;

import io.lolance.contracts.events.NewsPublished;
import java.time.Instant;
import java.util.UUID;

public record NewsEvent(
        UUID eventId,
        UUID newsId,
        String ticker,
        NewsPublished.NewsType newsType,
        String headline,
        Instant publishedAt
) {}