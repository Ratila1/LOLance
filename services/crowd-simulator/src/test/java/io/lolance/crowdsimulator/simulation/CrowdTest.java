package io.lolance.crowdsimulator.simulation;

import io.lolance.crowdsimulator.catalog.HypeWave;
import io.lolance.crowdsimulator.catalog.MemeRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
    void hotWaveRisesHoldsAndReturnsToColdBaseline() {
        var start = Instant.EPOCH;
        var wave = new HypeWave(MemeRegistry.HypeTier.HOT, 1500, start, 20, 30, 20);
        assertThat(wave.viewsPerSecond(20, start)).isEqualTo(20);
        assertThat(wave.viewsPerSecond(20, start.plusSeconds(10))).isEqualTo(760);
        assertThat(wave.phase(start.plusSeconds(20))).isEqualTo(HypeWave.Phase.PEAK);
        assertThat(wave.viewsPerSecond(20, start.plusSeconds(45))).isEqualTo(1500);
        assertThat(wave.phase(start.plusSeconds(50))).isEqualTo(HypeWave.Phase.FADING);
        assertThat(wave.viewsPerSecond(20, start.plusSeconds(60))).isEqualTo(760);
        assertThat(wave.phase(start.plusSeconds(70))).isNull();
        assertThat(wave.viewsPerSecond(20, start.plusSeconds(70))).isEqualTo(20);
    }

    @Test
    void limitsHotWavesAndAllowsTheSameTickerToWinAgain() {
        Instant start = Instant.EPOCH;
        var registry = mock(MemeRegistry.class);
        var active = new LinkedHashMap<String, MemeRegistry.Meme>();
        for (int i = 0; i < 6; i++) {
            String ticker = "MEME-" + i;
            active.put(ticker, new MemeRegistry.Meme(ticker, 20, null, null));
        }
        when(registry.snapshot()).thenAnswer(call -> List.copyOf(active.values()));
        doAnswer(call -> {
            String ticker = call.getArgument(0);
            HypeWave wave = call.getArgument(1);
            active.computeIfPresent(ticker, (key, meme) -> new MemeRegistry.Meme(key, 20, null, wave));
            return null;
        }).when(registry).startWave(anyString(), any(HypeWave.class), any(Instant.class));
        var simulation = new CrowdSimulation(registry, new CrowdReactionGenerator(),
                mock(MemeReactionClient.class), Clock.fixed(start, ZoneOffset.UTC),
                new SimpleMeterRegistry(), 2000, 30, 0.25, 1, 1);

        simulation.startRandomWave(start, new Random(11));
        String firstWinner = active.values().stream().filter(meme -> meme.hasActiveWave(start))
                .findFirst().orElseThrow().ticker();
        for (int i = 0; i < 5; i++) {
            simulation.startRandomWave(start, new Random(11));
        }
        assertThat(active.values().stream().map(meme -> meme.wave().tier()).toList())
                .containsExactlyInAnyOrder(MemeRegistry.HypeTier.HOT, MemeRegistry.HypeTier.HOT,
                        MemeRegistry.HypeTier.HOT, MemeRegistry.HypeTier.HOT, MemeRegistry.HypeTier.HOT,
                        MemeRegistry.HypeTier.WARM);

        Instant later = start.plusSeconds(180);
        simulation.startRandomWave(later, new Random(11));
        assertThat(active.get(firstWinner).wave().startsAt()).isEqualTo(later);
    }

    @Test
    void surgeFadesToBaseRate() {
        var until = Instant.EPOCH.plusSeconds(60);
        var meme = new MemeRegistry.Meme("ABC", 20, new MemeRegistry.Surge(31, until), null);
        assertThat(meme.factor(Instant.EPOCH, 30)).isEqualTo(31);
        assertThat(meme.factor(until.plusSeconds(15), 30)).isEqualTo(16);
        assertThat(meme.factor(until.plusSeconds(60), 30)).isEqualTo(1);
    }
}
