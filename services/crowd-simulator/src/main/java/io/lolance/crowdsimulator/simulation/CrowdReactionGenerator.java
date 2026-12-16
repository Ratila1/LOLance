package io.lolance.crowdsimulator.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import org.springframework.stereotype.Component;

@Component
public class CrowdReactionGenerator {
    /** Generates batches for one ticker using the current thread's random generator. */
    List<ReactionBatch> generate(String ticker, double expectedViews) {
        return generate(ticker, expectedViews, ThreadLocalRandom.current());
    }

    /** Uses one shared fluctuation so views, likes and reposts rise and fall together. */
    List<ReactionBatch> generate(String ticker, double expectedViews, RandomGenerator random) {
        var result = new ArrayList<ReactionBatch>(3);
        // Share short-term fluctuations between all three types of reaction.
        double views = expectedViews * random.nextDouble(0.75, 1.25);
        appendBatches(result, ticker, ReactionType.VIEW, views, random);
        appendBatches(result, ticker, ReactionType.LIKE, views / 10, random);
        appendBatches(result, ticker, ReactionType.REPOST, views / 100, random);
        return result;
    }

    /** Rounds the expected count probabilistically and splits it into batches accepted by the meme API. */
    private void appendBatches(List<ReactionBatch> batches, String ticker, ReactionType type,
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
