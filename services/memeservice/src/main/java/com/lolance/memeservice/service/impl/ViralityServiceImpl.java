package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.event.MemeListed;
import com.lolance.memeservice.integration.exchange.MemeListingPolicy;
import com.lolance.memeservice.mapper.MemeMapper;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.MemeViralitySnapshot;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeViralitySnapshotRepository;
import com.lolance.memeservice.service.ViralityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
@RequiredArgsConstructor
public class ViralityServiceImpl implements ViralityService {

    private static final double MIN_SCORE = 1.0;
    private static final double MAX_SCORE = 99.9;
    private static final double MIN_MAX_ENGAGEMENT = 100.0;

    private final MemeRepository memeRepository;
    private final MemeViralitySnapshotRepository snapshotRepository;

    @Autowired(required = false)
    private MemeListingPolicy listingPolicy;
    @Autowired(required = false)
    private MemeMapper memeMapper;
    @Autowired(required = false)
    private ApplicationEventPublisher applicationEventPublisher;
    @Value("${meme.listing.initial-price-minor:1000}")
    private long initialPriceMinor = MemeListed.DEFAULT_INITIAL_PRICE_MINOR;

    @Override
    @Transactional
    public void updateViralityTick() {
        List<Meme> activeMemes = memeRepository.findAllByStatus(MemeStatus.ACTIVE);
        if (activeMemes.isEmpty()) {
            return;
        }

        ThreadLocalRandom random = ThreadLocalRandom.current();
        record PendingTick(
            Meme meme,
            TrendPhase nextPhase,
            long addedViews,
            long addedLikes,
            long addedReposts,
            double engagement
        ) {
        }

        List<PendingTick> pending = new ArrayList<>(activeMemes.size());
        double maxEngagement = MIN_MAX_ENGAGEMENT;

        for (Meme meme : activeMemes) {
            double previousScore = meme.getViralityScore();
            TrendPhase nextPhase = nextPhase(meme.getTrendPhase(), previousScore, random);
            long addedViews = computeAddedViews(nextPhase, previousScore, random);
            long addedLikes = Math.max(0L, Math.round(addedViews * random.nextDouble(0.05, 0.14)));
            long addedReposts = Math.max(0L, Math.round(addedLikes * random.nextDouble(0.08, 0.25)));

            double totalViews = meme.getViewsCount() + addedViews;
            double totalLikes = meme.getLikesCount() + addedLikes;
            double totalReposts = meme.getRepostsCount() + addedReposts;
            double engagement = totalViews * 0.02 + totalLikes + totalReposts * 2.5;
            if (engagement > maxEngagement) {
                maxEngagement = engagement;
            }

            pending.add(new PendingTick(meme, nextPhase, addedViews, addedLikes, addedReposts, engagement));
        }

        List<MemeViralitySnapshot> snapshots = new ArrayList<>(pending.size());
        for (PendingTick item : pending) {
            Meme meme = item.meme();
            double previousScore = meme.getViralityScore();
            double relativeRatio = Math.min(1.0, item.engagement() / maxEngagement);
            double relativePart = 75.0 * Math.pow(relativeRatio, 0.75);
            double phaseMomentum = computePhaseMomentum(item.nextPhase(), random);
            double targetScore = Math.max(MIN_SCORE, Math.min(MAX_SCORE, relativePart + phaseMomentum));
            double nextScore = Math.max(
                MIN_SCORE,
                Math.min(MAX_SCORE, Math.round((previousScore * 0.5 + targetScore * 0.5) * 100.0) / 100.0)
            );

            double roundedVelocity = Math.round((nextScore - previousScore) * 100.0) / 100.0;
            ForecastDirection forecastDirection = computeForecastDirection(roundedVelocity);
            double forecastScore = computeForecastScore(nextScore, roundedVelocity, item.nextPhase());

            boolean wasEligible = listingPolicy != null && listingPolicy.isEligible(meme);
            meme.recordAnalyticsTick(
                item.addedViews(),
                item.addedLikes(),
                item.addedReposts(),
                nextScore,
                item.nextPhase(),
                forecastScore,
                forecastDirection
            );
            if (!wasEligible
                && listingPolicy != null
                && memeMapper != null
                && applicationEventPublisher != null
                && listingPolicy.isEligible(meme)) {
                listingPolicy.publishListed(
                    memeMapper.toResponse(meme),
                    applicationEventPublisher,
                    initialPriceMinor
                );
            }

            snapshots.add(MemeViralitySnapshot.builder()
                .meme(meme)
                .viralityScore(nextScore)
                .velocity(roundedVelocity)
                .syntheticViews(meme.getViewsCount())
                .syntheticReactions(meme.getLikesCount() + meme.getRepostsCount())
                .phase(item.nextPhase())
                .build());
        }

        snapshotRepository.saveAll(snapshots);
        log.debug("Updated analytics and virality snapshots for {} active memes", activeMemes.size());
    }

    private ForecastDirection computeForecastDirection(double velocity) {
        if (velocity > 0.5) {
            return ForecastDirection.UP;
        }
        if (velocity < -0.5) {
            return ForecastDirection.DOWN;
        }
        return ForecastDirection.STABLE;
    }

    private double computeForecastScore(double currentScore, double velocity, TrendPhase phase) {
        double phaseFactor = switch (phase) {
            case RISING -> 1.35;
            case PEAK -> 0.8;
            case COOLING -> 1.1;
            case STABLE -> 0.5;
        };
        double raw = currentScore + velocity * 2.5 * phaseFactor;
        double clamped = Math.max(MIN_SCORE, Math.min(MAX_SCORE, raw));
        return Math.round(clamped * 100.0) / 100.0;
    }

    private TrendPhase nextPhase(TrendPhase current, double score, ThreadLocalRandom random) {
        double roll = random.nextDouble();
        return switch (current) {
            case STABLE -> roll < 0.25 ? TrendPhase.RISING : TrendPhase.STABLE;
            case RISING -> (score > 75.0 && roll < 0.40) || roll < 0.15 ? TrendPhase.PEAK : TrendPhase.RISING;
            case PEAK -> roll < 0.45 ? TrendPhase.COOLING : TrendPhase.PEAK;
            case COOLING -> score < 15.0 || roll < 0.25 ? TrendPhase.STABLE : TrendPhase.COOLING;
        };
    }

    private long computeAddedViews(TrendPhase phase, double score, ThreadLocalRandom random) {
        double multiplier = switch (phase) {
            case RISING -> random.nextDouble(1.2, 3.5);
            case PEAK -> random.nextDouble(1.8, 4.5);
            case STABLE -> random.nextDouble(0.3, 1.0);
            case COOLING -> random.nextDouble(0.1, 0.5);
        };
        return Math.max(1L, Math.round(score * multiplier));
    }

    private double computePhaseMomentum(TrendPhase phase, ThreadLocalRandom random) {
        return switch (phase) {
            case PEAK -> random.nextDouble(16.0, 24.0);
            case RISING -> random.nextDouble(10.0, 18.0);
            case STABLE -> random.nextDouble(2.0, 8.0);
            case COOLING -> random.nextDouble(-4.0, 3.0);
        };
    }
}
