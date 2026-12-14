package io.lolance.crowdsimulator;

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
class MemeRegistry implements ConsumerAwareRebalanceListener {
    record Surge(double multiplier, Instant until) {}

    record Meme(String ticker, int viewsPerSecond, Surge surge) {
        double factor(Instant now, int fadeSeconds) {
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
    private Map<TopicPartition, Long> boundaries = Map.of();

    @Override
    public void onPartitionsRevokedBeforeCommit(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        reset();
    }

    @Override
    public void onPartitionsLost(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        reset();
    }

    private void reset() {
        ready = false;
        active.clear();
        boundaries = Map.of();
    }

    @Override
    public void onPartitionsAssigned(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        reset();
        var assigned = consumer.assignment();
        if (assigned.isEmpty()) {
            return;
        }
        // A committed group offset cannot restore an empty in-memory registry.
        boundaries = consumer.endOffsets(assigned);
        consumer.seekToBeginning(assigned);
        checkReplay(consumer);
    }

    void checkReplay(Consumer<?, ?> consumer) {
        if (!ready && !boundaries.isEmpty()) {
            ready = boundaries.entrySet().stream()
                    .allMatch(end -> consumer.position(end.getKey()) >= end.getValue());
        }
    }

    void list(String ticker) {
        active.computeIfAbsent(ticker, key -> new Meme(key, ThreadLocalRandom.current().nextInt(5, 51), null));
    }

    void delist(String ticker) {
        active.remove(ticker);
    }

    boolean boost(String ticker, Surge surge) {
        return ready && active.computeIfPresent(ticker,
                (key, meme) -> new Meme(key, meme.viewsPerSecond(), surge)) != null;
    }

    boolean contains(String ticker) {
        return ready && active.containsKey(ticker);
    }

    List<Meme> snapshot() {
        return ready ? List.copyOf(active.values()) : List.of();
    }

    boolean ready() {
        return ready;
    }
}
