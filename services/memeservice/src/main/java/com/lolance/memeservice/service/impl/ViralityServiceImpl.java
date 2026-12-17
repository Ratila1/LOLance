package com.lolance.memeservice.service.impl;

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
    private static final double MAX_SCORE = 100.0;

    private final MemeRepository memeRepository;
    private final MemeViralitySnapshotRepository snapshotRepository;

    @Override
    @Transactional
    public void updateViralityTick() {
        List<Meme> activeMemes = memeRepository.findAllByStatus(MemeStatus.ACTIVE);
        if (activeMemes.isEmpty()) {
            return;
        }

        ThreadLocalRandom random = ThreadLocalRandom.current();
        List<MemeViralitySnapshot> snapshots = new ArrayList<>(activeMemes.size());
        for (Meme meme : activeMemes) {
            double previousScore = meme.getViralityScore();
            TrendPhase nextPhase = nextPhase(meme.getTrendPhase(), previousScore, random);
            double rawVelocity = computeVelocity(nextPhase, random);
            double nextScore = Math.max(
                MIN_SCORE,
                Math.min(MAX_SCORE, Math.round((previousScore + rawVelocity) * 100.0) / 100.0)
            );

            long addedViews = Math.max(5L, Math.round(nextScore * random.nextDouble(2.0, 8.0)));
            long addedLikes = Math.max(1L, Math.round(addedViews * random.nextDouble(0.05, 0.16)));
            long addedReposts = Math.max(0L, Math.round(addedLikes * random.nextDouble(0.10, 0.35)));

            double roundedVelocity = Math.round((nextScore - previousScore) * 100.0) / 100.0;
            ForecastDirection forecastDirection = computeForecastDirection(roundedVelocity);
            double forecastScore = computeForecastScore(nextScore, roundedVelocity, nextPhase);

            meme.recordAnalyticsTick(
                addedViews,
                addedLikes,
                addedReposts,
                nextScore,
                nextPhase,
                forecastScore,
                forecastDirection
            );

            snapshots.add(MemeViralitySnapshot.builder()
                .meme(meme)
                .viralityScore(nextScore)
                .velocity(roundedVelocity)
                .syntheticViews(meme.getViewsCount())
                .syntheticReactions(meme.getLikesCount() + meme.getRepostsCount())
                .phase(nextPhase)
                .build());
        }

        snapshotRepository.saveAll(snapshots);
        log.debug("Updated analytics and virality snapshots for {} active memes", activeMemes.size());
    }

    private ForecastDirection computeForecastDirection(double velocity) {
        if (velocity > 1.0) {
            return ForecastDirection.UP;
        }
        if (velocity < -1.0) {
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
        double clamped = Math.max(1.0, Math.min(100.0, raw));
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

    private double computeVelocity(TrendPhase phase, ThreadLocalRandom random) {
        return switch (phase) {
            case RISING -> random.nextDouble(2.0, 12.0);
            case PEAK -> random.nextDouble(-2.5, 4.5);
            case COOLING -> random.nextDouble(-10.0, -1.5);
            case STABLE -> random.nextDouble(-1.5, 2.0);
        };
    }
}
