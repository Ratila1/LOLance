package io.lolance.crowdsimulator;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class CrowdSimulation {
    record Settings(@NotNull @DecimalMin("0") @DecimalMax("100") Double baseRate,
                    @NotNull @DecimalMin("0") @DecimalMax("1") Double viralProbabilityPerMin) {
        Settings {
            if (baseRate == null || !(baseRate >= 0 && baseRate <= 100)
                    || viralProbabilityPerMin == null
                    || !(viralProbabilityPerMin >= 0 && viralProbabilityPerMin <= 1)) {
                throw new IllegalArgumentException("Invalid crowd settings");
            }
        }
    }

    record State(boolean ready, Settings settings, Map<String, Double> multipliers) {}

    private final MemeRegistry registry;
    private final CrowdReactionGenerator generator;
    private final MemeReactionClient client;
    private final Clock clock;
    private final int tickMillis;
    private final int fadeSeconds;
    private volatile Settings settings;

    CrowdSimulation(MemeRegistry registry, CrowdReactionGenerator generator, MemeReactionClient client,
                    Clock clock, MeterRegistry metrics, @Value("${crowd.tick-ms}") int tickMillis,
                    @Value("${crowd.fade-seconds}") int fadeSeconds,
                    @Value("${crowd.base-rate}") double baseRate,
                    @Value("${crowd.viral-probability-per-min}") double viralProbabilityPerMin) {
        if (tickMillis < 10 || tickMillis > 10_000 || fadeSeconds < 1) {
            throw new IllegalArgumentException("Invalid tick or fade duration");
        }
        this.registry = registry;
        this.generator = generator;
        this.client = client;
        this.clock = clock;
        this.tickMillis = tickMillis;
        this.fadeSeconds = fadeSeconds;
        settings = new Settings(baseRate, viralProbabilityPerMin);
        metrics.gauge("crowd.active.viral", this, simulation -> simulation.activeSurges());
        metrics.gauge("crowd.catalog.ready", registry, memes -> memes.ready() ? 1 : 0);
    }

    @Scheduled(fixedRateString = "${crowd.tick-ms}")
    void tick() {
        Instant now = clock.instant();
        double rate = settings.baseRate() * tickMillis / 1000.0;
        var active = registry.snapshot();
        if (rate == 0 || active.isEmpty()) {
            return;
        }
        // Rotate the first ticker so overload does not always starve the same memes.
        int start = ThreadLocalRandom.current().nextInt(active.size());
        for (int i = 0; i < active.size(); i++) {
            var meme = active.get((start + i) % active.size());
            double views = meme.viewsPerSecond() * rate * meme.factor(now, fadeSeconds);
            generator.generate(meme.ticker(), views).forEach(client::enqueue);
        }
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void randomSurge() {
        var random = ThreadLocalRandom.current();
        if (random.nextDouble() >= settings.viralProbabilityPerMin()) {
            return;
        }
        var active = registry.snapshot();
        if (!active.isEmpty()) {
            String ticker = active.get(random.nextInt(active.size())).ticker();
            boost(ticker, random.nextInt(20, 51), 60);
        }
    }

    boolean boost(String ticker, int multiplier, int durationSec) {
        return registry.boost(ticker, new MemeRegistry.Surge(multiplier, clock.instant().plusSeconds(durationSec)));
    }

    void configure(Settings replacement) {
        settings = replacement;
    }

    State state() {
        Instant now = clock.instant();
        Map<String, Double> factors = new TreeMap<>();
        registry.snapshot().forEach(meme -> factors.put(meme.ticker(), meme.factor(now, fadeSeconds)));
        return new State(registry.ready(), settings, factors);
    }

    private long activeSurges() {
        Instant now = clock.instant();
        return registry.snapshot().stream().filter(meme -> meme.factor(now, fadeSeconds) > 1).count();
    }
}
