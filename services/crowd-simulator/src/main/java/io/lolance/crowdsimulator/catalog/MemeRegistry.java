package io.lolance.crowdsimulator.catalog;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;
import org.springframework.stereotype.Component;

@Component
public class MemeRegistry implements ConsumerAwareRebalanceListener {
    public enum HypeTier {
        HOT, WARM, COLD
    }

    public record Surge(double multiplier, Instant until) {}

    public record Meme(String ticker, int viewsPerSecond, HypeTier tier, Surge surge) {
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

    /** Assigns a baseline view rate and random hype tier once per listing. */
    void list(String ticker) {
        active.computeIfAbsent(ticker, key -> {
            var random = ThreadLocalRandom.current();
            var tier = random.nextDouble() < 0.10 ? HypeTier.HOT
                    : random.nextDouble() < 0.40 ? HypeTier.WARM
                    : HypeTier.COLD;
            int views = switch (tier) {
                case HOT -> random.nextInt(1000, 2001);
                case WARM -> random.nextInt(200, 501);
                case COLD -> random.nextInt(10, 101);
            };
            return new Meme(key, views, tier, null);
        });
    }

    /** Removes the ticker so future ticks and pending deliveries skip it. */
    void delist(String ticker) {
        active.remove(ticker);
    }

    /** Replaces the boost only for a currently active ticker after replay. */
    public boolean boost(String ticker, Surge surge) {
        return ready && active.computeIfPresent(ticker,
                (key, meme) -> new Meme(key, meme.viewsPerSecond(), meme.tier(), surge)) != null;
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
