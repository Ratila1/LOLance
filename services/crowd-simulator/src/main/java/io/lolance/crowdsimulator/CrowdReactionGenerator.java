package io.lolance.crowdsimulator;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import org.springframework.stereotype.Component;

@Component
public class CrowdReactionGenerator {
    List<ReactionBatch> generate(String ticker, double expectedViews) {
        return generate(ticker, expectedViews, ThreadLocalRandom.current());
    }

    List<ReactionBatch> generate(String ticker, double expectedViews, RandomGenerator random) {
        var result = new ArrayList<ReactionBatch>(3);
        // Share short-term fluctuations between all three types of reaction.
        double views = expectedViews * random.nextDouble(0.75, 1.25);
        emit(result, ticker, ReactionType.VIEW, views, random);
        emit(result, ticker, ReactionType.LIKE, views / 10, random);
        emit(result, ticker, ReactionType.REPOST, views / 100, random);
        return result;
    }

    private void emit(List<ReactionBatch> batches, String ticker, ReactionType type,
                      double expected, RandomGenerator random) {
        int count = (int) expected;
        if (random.nextDouble() < expected - count) {
            count++;
        }
        while (count > 0) {
            int amount = Math.min(count, 100_000);
            batches.add(new ReactionBatch(ticker, type, amount));
            count -= amount;
        }
    }
}
