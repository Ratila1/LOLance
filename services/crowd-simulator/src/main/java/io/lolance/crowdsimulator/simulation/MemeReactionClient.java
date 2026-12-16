package io.lolance.crowdsimulator.simulation;

import io.lolance.crowdsimulator.catalog.MemeRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class MemeReactionClient {
    private record Pending(ReactionBatch batch, long enqueuedAtNanos) {}
    private record Payload(ReactionType type, int count, String source) {}

    private final ArrayBlockingQueue<Pending> queue;
    private final ExecutorService executor;
    private final int workers;
    private final long maxAgeNanos;
    private final RestClient client;
    private final MemeRegistry registry;
    private final Map<ReactionType, Counter> sent = new EnumMap<>(ReactionType.class);
    private final MeterRegistry metrics;

    MemeReactionClient(RestClient.Builder builder, MemeRegistry registry, MeterRegistry metrics,
                       @Value("${crowd.meme-url}") String baseUrl, @Value("${INTERNAL_TOKEN:}") String token,
                       @Value("${crowd.workers}") int workers, @Value("${crowd.queue-size}") int capacity,
                       @Value("${crowd.max-age-ms}") long maxAgeMs) {
        if (workers < 1 || workers > 512 || capacity < 1 || capacity > 100_000 || maxAgeMs < 1) {
            throw new IllegalArgumentException("Invalid sender limits");
        }
        this.registry = registry;
        this.metrics = metrics;
        this.workers = workers;
        this.maxAgeNanos = TimeUnit.MILLISECONDS.toNanos(maxAgeMs);
        this.queue = new ArrayBlockingQueue<>(capacity);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(500)).build());
        factory.setReadTimeout(Duration.ofMillis(1000));
        if (!token.isBlank()) {
            builder.defaultHeader("X-Internal-Token", token);
        }
        client = builder.baseUrl(baseUrl).requestFactory(factory).build();
        for (var type : ReactionType.values()) {
            sent.put(type, metrics.counter("crowd.reactions.sent", "type", type.name()));
        }
        metrics.gauge("crowd.queue.size", queue, ArrayBlockingQueue::size);
    }

    /** Starts the configured number of workers draining the same bounded queue. */
    @PostConstruct
    void start() {
        for (int i = 0; i < workers; i++) {
            executor.execute(this::drain);
        }
    }

    /** Interrupts workers on shutdown. */
    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    /** Offers a batch to the bounded queue without blocking the simulation tick. */
    void enqueue(ReactionBatch batch) {
        if (!queue.offer(new Pending(batch, System.nanoTime()))) {
            dropped("full");
        }
    }

    /** Delivers queued batches until shutdown interrupts the worker. */
    private void drain() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                deliverBatch(queue.take());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException error) {
                dropped("unexpected");
                System.getLogger(getClass().getName()).log(System.Logger.Level.ERROR,
                        "Reaction delivery failed", error);
            }
        }
    }

    /**
     * Retries throttling and connection failures while the batch is fresh. A read timeout may follow
     * acceptance, so it ends delivery.
     */
    private void deliverBatch(Pending pending) throws InterruptedException {
        var batch = pending.batch();
        for (int attempt = 0; attempt < 3; attempt++) {
            if (System.nanoTime() - pending.enqueuedAtNanos() > maxAgeNanos || !registry.contains(batch.ticker())) {
                dropped("expired");
                return;
            }
            try {
                int status = client.post().uri("/api/memes/{ticker}/reactions", batch.ticker())
                        .body(new Payload(batch.type(), batch.count(), "crowd-simulator"))
                        .exchange((request, response) -> response.getStatusCode().value());
                if (status == 202) {
                    sent.get(batch.type()).increment(batch.count());
                    return;
                }
                if (status != 429) {
                    dropped("http_" + status);
                    return;
                }
            } catch (ResourceAccessException error) {
                // A read timeout may follow acceptance. Retrying would inflate hype.
                if (!error.contains(ConnectException.class)) {
                    dropped("uncertain");
                    return;
                }
            } catch (RestClientException error) {
                dropped("client");
                return;
            }
            if (attempt < 2) {
                Thread.sleep(ThreadLocalRandom.current().nextLong(50, 150) << attempt);
            }
        }
        dropped("exhausted");
    }

    private void dropped(String reason) {
        metrics.counter("crowd.batches.dropped", "reason", reason).increment();
    }
}
