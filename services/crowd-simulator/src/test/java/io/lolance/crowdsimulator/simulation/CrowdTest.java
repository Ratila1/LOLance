package io.lolance.crowdsimulator.simulation;

import io.lolance.crowdsimulator.catalog.MemeRegistry;
import java.time.Instant;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CrowdTest {
    @Test
    void fractionalRepostsSurviveAndBatchesStayInRange() {
        var generator = new CrowdReactionGenerator();
        var random = new Random(7);
        long total = 0;
        for (int i = 0; i < 10_000; i++) {
            for (var batch : generator.generate("ABC", 20, random)) {
                if (batch.type() == ReactionType.REPOST) {
                    total += batch.count();
                }
            }
        }
        assertThat(total).isBetween(1800L, 2200L);
        assertThat(generator.generate("ABC", 250_000, random))
                .allSatisfy(batch -> assertThat(batch.count()).isBetween(1, 100_000));
        assertThat(generator.generate("ABC", 0, random)).isEmpty();
    }

    @Test
    void surgeFadesToBaseRate() {
        var until = Instant.EPOCH.plusSeconds(60);
        var meme = new MemeRegistry.Meme("ABC", 20, MemeRegistry.HypeTier.WARM, new MemeRegistry.Surge(31, until));
        assertThat(meme.factor(Instant.EPOCH, 30)).isEqualTo(31);
        assertThat(meme.factor(until.plusSeconds(15), 30)).isEqualTo(16);
        assertThat(meme.factor(until.plusSeconds(60), 30)).isEqualTo(1);
    }
}
