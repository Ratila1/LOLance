package com.lolance.memeservice.integration.exchange;

import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.event.MemeExchangePublishRequested;
import com.lolance.memeservice.event.MemeListed;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.enums.MemeStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Determines whether an active meme has reached enough organic/synthetic traction
 * to be listed as a tradable instrument on exchange-service.
 */
@Component
public class MemeListingPolicy {

    private final long minLikes;
    private final double minViralityScore;

    @Autowired
    public MemeListingPolicy(
        @Value("${meme.listing.min-likes:20000}") long minLikes,
        @Value("${meme.listing.min-virality-score:0}") double minViralityScore
    ) {
        this.minLikes = Math.max(0L, minLikes);
        this.minViralityScore = Math.max(0.0, minViralityScore);
    }

    public static MemeListingPolicy allowAll() {
        return new MemeListingPolicy(0L, 0.0);
    }

    public boolean isEligible(Meme meme) {
        if (meme == null || meme.getStatus() != MemeStatus.ACTIVE) {
            return false;
        }
        return meme.getLikesCount() >= minLikes && meme.getViralityScore() >= minViralityScore;
    }

    public void publishListedIfEligible(
        Meme meme,
        MemeResponse response,
        ApplicationEventPublisher publisher,
        long initialPriceMinor
    ) {
        if (!isEligible(meme)) {
            return;
        }
        publishListed(response, publisher, initialPriceMinor);
    }

    public void publishCreated(
        MemeResponse response,
        ApplicationEventPublisher publisher,
        long initialPriceMinor
    ) {
        publisher.publishEvent(toMemeListed(response, initialPriceMinor));
    }

    public void publishListed(
        MemeResponse response,
        ApplicationEventPublisher publisher,
        long initialPriceMinor
    ) {
        publisher.publishEvent(new MemeExchangePublishRequested(toMemeListed(response, initialPriceMinor)));
    }

    private MemeListed toMemeListed(MemeResponse response, long initialPriceMinor) {
        List<String> tags = response.tags() != null ? List.copyOf(response.tags()) : List.of();
        return MemeListed.of(
            response.id(),
            response.ticker(),
            response.title(),
            response.imageUrl(),
            tags,
            initialPriceMinor
        );
    }
}
