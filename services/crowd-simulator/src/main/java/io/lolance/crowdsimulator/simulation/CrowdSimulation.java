package io.lolance.crowdsimulator.simulation;

import io.lolance.crowdsimulator.catalog.MemeRegistry;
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
public class CrowdSimulation {
    public record Settings(@NotNull @DecimalMin("0") @DecimalMax("100") Double baseRate,
                    @NotNull @DecimalMin("0") @DecimalMax("1") Double viralProbabilityPerMin) {
        public Settings {
            if (baseRate == null || !(baseRate >= 0 && baseRate <= 100)
                    || viralProbabilityPerMin == null
                    || !(viralProbabilityPerMin >= 0 && viralProbabilityPerMin <= 1)) {
                throw new IllegalArgumentException("Invalid crowd settings");
            }
        }
    }

    public record State(boolean ready, Settings settings, Map<String, Double> multipliers) {}

    private final MemeRegistry registry;
    private final CrowdReactionGenerator generator;
    private final MemeReactionClient client;
    private final Clock clock;
    private final int tickMillis;
    private final int fadeSeconds;
    private final double tickMemesPercent;
    private volatile Settings settings;

    CrowdSimulation(MemeRegistry registry, CrowdReactionGenerator generator, MemeReactionClient client,
                    Clock clock, MeterRegistry metrics, @Value("${crowd.tick-ms}") int tickMillis,
                    @Value("${crowd.fade-seconds}") int fadeSeconds,
                    @Value("${crowd.tick-memes-percent:0.25}") double tickMemesPercent,
                    @Value("${crowd.base-rate}") double baseRate,
                    @Value("${crowd.viral-probability-per-min}") double viralProbabilityPerMin) {
        if (tickMillis < 10 || tickMillis > 10_000 || fadeSeconds < 1) {
            throw new IllegalArgumentException("Invalid tick or fade duration");
        }
        if (tickMemesPercent <= 0 || tickMemesPercent > 1) {
            throw new IllegalArgumentException("tick-memes-percent must be in (0, 1]");
        }
        this.registry = registry;
        this.generator = generator;
        this.client = client;
        this.clock = clock;
        this.tickMillis = tickMillis;
        this.fadeSeconds = fadeSeconds;
        this.tickMemesPercent = tickMemesPercent;
        settings = new Settings(baseRate, viralProbabilityPerMin);
        metrics.gauge("crowd.active.viral", this, simulation -> simulation.activeSurges());
        metrics.gauge("crowd.catalog.ready", registry, memes -> memes.ready() ? 1 : 0);
    }

    /**
     * Generates one tick of activity. Only a random subset of memes is processed per tick to bound CPU
     * and to spread load unevenly across the catalog.
     */
    @Scheduled(fixedRateString = "${crowd.tick-ms}")
    void tick() {
        Instant now = clock.instant();
        double tickRate = settings.baseRate() * tickMillis / 1000.0;
        var activeMemes = registry.snapshot();
        if (tickRate == 0 || activeMemes.isEmpty()) {
            return;
        }
        int toProcess = Math.max(1, (int) Math.ceil(activeMemes.size() * tickMemesPercent));
        var random = ThreadLocalRandom.current();
        for (int i = 0; i < toProcess; i++) {
            enqueueReactions(activeMemes.get(random.nextInt(activeMemes.size())), now, tickRate);
        }
    }

    /** Converts the per-second baseline to expected views for this tick. */
    private void enqueueReactions(MemeRegistry.Meme meme, Instant now, double tickRate) {
        double expectedViews = meme.viewsPerSecond() * tickRate * meme.factor(now, fadeSeconds);
        generator.generate(meme.ticker(), expectedViews).forEach(client::enqueue);
    }

    /** Runs the once-per-minute chance of boosting a randomly selected active meme. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void randomSurge() {
        var random = ThreadLocalRandom.current();
        if (random.nextDouble() >= settings.viralProbabilityPerMin()) {
            return;
        }
        var activeMemes = registry.snapshot();
        if (!activeMemes.isEmpty()) {
            String ticker = activeMemes.get(random.nextInt(activeMemes.size())).ticker();
            boost(ticker, random.nextInt(20, 51), 60);
        }
    }

    /** Sets the boost end time. The multiplier fades back to one after that time. */
    public boolean boost(String ticker, int multiplier, int durationSec) {
        return registry.boost(ticker, new MemeRegistry.Surge(multiplier, clock.instant().plusSeconds(durationSec)));
    }

    /** Makes the new settings visible to subsequent simulation ticks. */
    public void configure(Settings replacement) {
        settings = replacement;
    }

    /** Takes a snapshot of the current settings and active multipliers. */
    public State state() {
        Instant now = clock.instant();
        Map<String, Double> factors = new TreeMap<>();
        registry.snapshot().forEach(meme -> factors.put(meme.ticker(), meme.factor(now, fadeSeconds)));
        return new State(registry.ready(), settings, factors);
    }

    /** Counts both full-strength and fading boosts for the gauge. */
    private long activeSurges() {
        Instant now = clock.instant();
        return registry.snapshot().stream().filter(meme -> meme.factor(now, fadeSeconds) > 1).count();
    }
}
