package io.lolance.crowdsimulator.catalog;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;
import org.springframework.stereotype.Component;

@Component
public class MemeRegistry implements ConsumerAwareRebalanceListener {
    public enum HypeTier {
        HOT(1000, 2000), WARM(200, 500), COLD(10, 100);

        private final int minViews;
        private final int maxViews;

        HypeTier(int minViews, int maxViews) {
            this.minViews = minViews;
            this.maxViews = maxViews;
        }

        public int sampleViews(RandomGenerator random) {
            return random.nextInt(minViews, maxViews + 1);
        }
    }

    public record Surge(double multiplier, Instant until) {}

    public record Meme(String ticker, int viewsPerSecond, Surge surge, HypeWave wave) {
        /** A meme can start another wave as soon as the current one ends. */
        public boolean hasActiveWave(Instant now) {
            return wave != null && wave.phase(now) != null;
        }

        /** Keeps the boost at full strength until expiry, then fades it linearly back to one. */
        public double factor(Instant now, int fadeSeconds) {
            if (surge == null) {
                return 1;
            }
            double elapsed = (now.toEpochMilli() - surge.until().toEpochMilli()) / 1000.0;
            double remaining = Math.clamp(1 - elapsed / fadeSeconds, 0, 1);
            return 1 + (surge.multiplier() - 1) * remaining;
        }
    }

    private final Map<String, Meme> active = new ConcurrentHashMap<>();
    private volatile boolean ready;
    private Map<TopicPartition, Long> replayEndOffsets = Map.of();

    @Override
    public void onPartitionsRevokedBeforeCommit(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        reset();
    }

    @Override
    public void onPartitionsLost(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        reset();
    }

    /** Hides and clears the old catalog before a partition reassignment. */
    private void reset() {
        ready = false;
        active.clear();
        replayEndOffsets = Map.of();
    }

    /** Starts a fresh replay and captures the end offsets that define when the catalog is ready. */
    @Override
    public void onPartitionsAssigned(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        reset();
        var assigned = consumer.assignment();
        if (assigned.isEmpty()) {
            return;
        }
        // A committed group offset cannot restore an empty in-memory registry.
        replayEndOffsets = consumer.endOffsets(assigned);
        consumer.seekToBeginning(assigned);
        checkReplay(consumer);
    }

    /** Enables simulation once every assigned partition reaches its recorded end offset. */
    void checkReplay(Consumer<?, ?> consumer) {
        if (!ready && !replayEndOffsets.isEmpty()) {
            ready = replayEndOffsets.entrySet().stream()
                    .allMatch(end -> consumer.position(end.getKey()) >= end.getValue());
        }
    }

    /** Assigns a cold baseline once per listing. Warm and hot rates belong to waves. */
    void list(String ticker) {
        active.computeIfAbsent(ticker, key ->
                new Meme(key, HypeTier.COLD.sampleViews(ThreadLocalRandom.current()), null, null));
    }

    /** Removes the ticker so future ticks and pending deliveries skip it. */
    void delist(String ticker) {
        active.remove(ticker);
    }

    /** Replaces the boost only for a currently active ticker after replay. */
    public boolean boost(String ticker, Surge surge) {
        return ready && active.computeIfPresent(ticker,
                (key, meme) -> new Meme(key, meme.viewsPerSecond(), surge, meme.wave())) != null;
    }

    /** Starts a wave only if the ticker is still listed and has no active wave. */
    public void startWave(String ticker, HypeWave wave, Instant now) {
        if (ready) {
            active.computeIfPresent(ticker, (key, meme) -> meme.hasActiveWave(now) ? meme
                    : new Meme(key, meme.viewsPerSecond(), meme.surge(), wave));
        }
    }

    public boolean contains(String ticker) {
        return ready && active.containsKey(ticker);
    }

    /** Returns a stable list for generators. An incomplete replay yields an empty list. */
    public List<Meme> snapshot() {
        return ready ? List.copyOf(active.values()) : List.of();
    }

    public boolean ready() {
        return ready;
    }
}
