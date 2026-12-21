package io.lolance.crowdsimulator.simulation;

import io.lolance.crowdsimulator.catalog.HypeWave;
import io.lolance.crowdsimulator.catalog.MemeRegistry;
import io.lolance.crowdsimulator.catalog.MemeRegistry.HypeTier;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class CrowdSimulation {
    private static final int WAVE_INTERVAL_MS = 10_000;
    private static final int MAX_HOT_WAVES = 5;
    private static final int MAX_WARM_WAVES = 8;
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

    public record WaveState(HypeTier tier, HypeWave.Phase phase, int peakViewsPerSecond) {}
    public record State(boolean ready, Settings settings, Map<String, Double> multipliers,
                        Map<String, WaveState> waves) {}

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
        if (!(tickMemesPercent > 0 && tickMemesPercent <= 1)) {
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

    /** Sends each active wave once, then samples the rest of the catalog for background activity. */
    @Scheduled(fixedRateString = "${crowd.tick-ms}")
    void tick() {
        Instant now = clock.instant();
        double tickRate = settings.baseRate() * tickMillis / 1000.0;
        var activeMemes = registry.snapshot();
        if (tickRate == 0 || activeMemes.isEmpty()) {
            return;
        }
        var background = new ArrayList<MemeRegistry.Meme>();
        for (var meme : activeMemes) {
            if (meme.hasActiveWave(now)) {
                enqueueReactions(meme, now, tickRate);
            } else {
                background.add(meme);
            }
        }
        int toProcess = (int) Math.ceil(background.size() * tickMemesPercent);
        var random = ThreadLocalRandom.current();
        for (int i = 0; i < toProcess; i++) {
            enqueueReactions(background.get(random.nextInt(background.size())), now, tickRate);
        }
    }

    /** Converts the per-second baseline to expected views for this tick. */
    private void enqueueReactions(MemeRegistry.Meme meme, Instant now, double tickRate) {
        generator.generate(meme.ticker(), viewsPerSecond(meme, now) * tickRate).forEach(client::enqueue);
    }

    /** Checks whether a new wave can start and draws uniformly from tickers without a wave. */
    @Scheduled(fixedDelay = WAVE_INTERVAL_MS, initialDelay = WAVE_INTERVAL_MS)
    void scheduleWave() {
        if (settings.baseRate() > 0) {
            startRandomWave(clock.instant(), ThreadLocalRandom.current());
        }
    }

    void startRandomWave(Instant now, RandomGenerator random) {
        var eligible = new ArrayList<MemeRegistry.Meme>();
        int hot = 0;
        int warm = 0;
        for (var meme : registry.snapshot()) {
            if (!meme.hasActiveWave(now)) {
                eligible.add(meme);
            } else if (meme.wave().tier() == HypeTier.HOT) {
                hot++;
            } else {
                warm++;
            }
        }
        if (eligible.isEmpty()) {
            return;
        }
        // Six checks per minute preserve the configured probability of at least one hot draw.
        double hotChance = 1 - Math.pow(1 - settings.viralProbabilityPerMin(), WAVE_INTERVAL_MS / 60_000.0);
        HypeTier tier;
        if (hot < MAX_HOT_WAVES && random.nextDouble() < hotChance) {
            tier = HypeTier.HOT;
        } else if (warm < MAX_WARM_WAVES) {
            tier = HypeTier.WARM;
        } else {
            return;
        }

        var meme = eligible.get(random.nextInt(eligible.size()));
        int peakViews = tier.sampleViews(random);
        var wave = tier == HypeTier.HOT
                ? new HypeWave(tier, peakViews, now, random.nextInt(15, 26),
                        random.nextInt(45, 76), random.nextInt(25, 46))
                : new HypeWave(tier, peakViews, now, random.nextInt(6, 13),
                        random.nextInt(12, 39), random.nextInt(10, 25));
        registry.startWave(meme.ticker(), wave, now);
    }

    /** Manual boosts can still override the current wave when they set a higher rate. */
    private double viewsPerSecond(MemeRegistry.Meme meme, Instant now) {
        double boosted = meme.viewsPerSecond() * meme.factor(now, fadeSeconds);
        return meme.hasActiveWave(now)
                ? Math.max(boosted, meme.wave().viewsPerSecond(meme.viewsPerSecond(), now)) : boosted;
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
        Map<String, WaveState> waves = new TreeMap<>();
        for (var meme : registry.snapshot()) {
            factors.put(meme.ticker(), viewsPerSecond(meme, now) / meme.viewsPerSecond());
            if (meme.hasActiveWave(now)) {
                var wave = meme.wave();
                waves.put(meme.ticker(), new WaveState(wave.tier(), wave.phase(now), wave.peakViewsPerSecond()));
            }
        }
        return new State(registry.ready(), settings, factors, waves);
    }

    /** Counts both full-strength and fading boosts for the gauge. */
    private long activeSurges() {
        Instant now = clock.instant();
        return registry.snapshot().stream().filter(meme -> meme.factor(now, fadeSeconds) > 1
                || (meme.hasActiveWave(now) && meme.wave().tier() == HypeTier.HOT)).count();
    }
}
