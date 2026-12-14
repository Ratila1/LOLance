package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.MemeComment;
import com.lolance.memeservice.model.MemeViralitySnapshot;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.repository.MemeCommentRepository;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeViralitySnapshotRepository;
import com.lolance.memeservice.service.ViralityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
@RequiredArgsConstructor
public class ViralityServiceImpl implements ViralityService {

    private static final List<String> SAMPLE_AUTHORS = List.of(
        "@капибара_на_чилле",
        "@кот_в_шоке",
        "@мемный_брокер",
        "@тренд_аналитик",
        "@олды_тут"
    );

    private static final List<String> SAMPLE_COMMENTS = List.of(
        "Этот мем точно уйдёт в топ сегодня!",
        "Беру на всю котлету, потенциал иксов очевиден.",
        "Жиза, буквально моя утренняя планёрка.",
        "Вижу разворот тренда, скоро будет пик.",
        "Классика, репостнул во все чаты."
    );

    private final MemeRepository memeRepository;
    private final MemeViralitySnapshotRepository snapshotRepository;
    private final MemeCommentRepository commentRepository;

    @Override
    @Scheduled(fixedDelayString = "${meme.virality.fixed-delay-ms:60000}")
    @Transactional
    public void updateViralityTick() {
        List<Meme> activeMemes = memeRepository.findAllByStatus(MemeStatus.ACTIVE);
        if (activeMemes.isEmpty()) {
            return;
        }

        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (Meme meme : activeMemes) {
            TrendPhase nextPhase = nextPhase(meme.getTrendPhase(), meme.getViralityScore(), random);
            double velocity = computeVelocity(nextPhase, random);
            double nextScore = Math.max(1.0, Math.round((meme.getViralityScore() + velocity) * 100.0) / 100.0);

            var lastSnapshot = snapshotRepository.findTopByMemeIdOrderByRecordedAtDesc(meme.getId());
            long previousViews = lastSnapshot.map(MemeViralitySnapshot::getSyntheticViews).orElse(meme.getViewsCount());
            long previousReactions = lastSnapshot.map(MemeViralitySnapshot::getSyntheticReactions).orElse(meme.getLikesCount() + meme.getRepostsCount());

            long addedViews = Math.max(5L, Math.round(nextScore * random.nextDouble(2.0, 8.0)));
            long addedLikes = Math.max(1L, Math.round(addedViews * random.nextDouble(0.05, 0.16)));
            long addedReposts = Math.max(0L, Math.round(addedLikes * random.nextDouble(0.10, 0.35)));
            long addedComments = random.nextDouble() < 0.65 ? random.nextLong(1, 3) : 0L;

            for (long i = 0; i < addedComments; i++) {
                String author = SAMPLE_AUTHORS.get(random.nextInt(SAMPLE_AUTHORS.size()));
                String text = SAMPLE_COMMENTS.get(random.nextInt(SAMPLE_COMMENTS.size()));
                commentRepository.save(MemeComment.builder()
                    .meme(meme)
                    .author(author)
                    .text(text)
                    .build());
            }

            double roundedVelocity = Math.round(velocity * 100.0) / 100.0;
            ForecastDirection forecastDirection = computeForecastDirection(roundedVelocity);
            double forecastScore = computeForecastScore(nextScore, roundedVelocity, nextPhase);

            meme.recordAnalyticsTick(
                addedViews,
                addedLikes,
                addedReposts,
                addedComments,
                nextScore,
                nextPhase,
                forecastScore,
                forecastDirection
            );

            MemeViralitySnapshot snapshot = MemeViralitySnapshot.builder()
                .meme(meme)
                .viralityScore(nextScore)
                .velocity(roundedVelocity)
                .syntheticViews(previousViews + addedViews)
                .syntheticReactions(previousReactions + addedLikes + addedReposts)
                .phase(nextPhase)
                .build();
            snapshotRepository.save(snapshot);
        }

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
