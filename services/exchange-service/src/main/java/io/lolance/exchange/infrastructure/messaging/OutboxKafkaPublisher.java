package io.lolance.exchange.infrastructure.messaging;

import io.lolance.exchange.domain.model.OutboxMessage;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Polls the outbox table and publishes messages to Kafka.
 * Invariant: claimed = attempted. claimBatch increments attempts and the
 * claimed value is returned; a failure of that claimed attempt is terminal
 * for DLT purposes when attempts &gt;= maxAttempts (no +1).
 */
@Component
@ConditionalOnProperty(prefix = "exchange.outbox.publisher", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OutboxKafkaPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxKafkaPublisher.class);

    private static final String HEADER_EVENT_ID = "event-id";
    private static final String HEADER_EVENT_TYPE = "event-type";
    private static final String HEADER_TRACEPARENT = "traceparent";
    private static final String HEADER_OUTBOX_ID = "outbox-id";
    private static final String HEADER_SCHEMA_VERSION = "schema-version";
    private static final byte[] SCHEMA_VERSION_1 = "1".getBytes(StandardCharsets.UTF_8);

    // DLT publish attempts cap before the row is terminally dead with an alert.
    static final int MAX_DLT_ATTEMPTS = 5;
    // Backoff: min(300s, 5s * 2^(attempts-1)) + jitter(0..base/2). Independent of lease.
    static final long BACKOFF_BASE_SECONDS = 5L;
    static final long BACKOFF_MAX_SECONDS = 300L;

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxPublisherProperties properties;
    private final Counter publishSuccessTotal;
    private final Counter publishFailureTotal;
    private final Counter dltTotal;
    private final AtomicLong pendingGauge = new AtomicLong(0);
    private final AtomicLong lagMillis = new AtomicLong(0);

    public OutboxKafkaPublisher(OutboxRepository outboxRepository,
                                KafkaTemplate<String, String> kafkaTemplate,
                                OutboxPublisherProperties properties,
                                MeterRegistry meterRegistry) {
        this.outboxRepository = outboxRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
        this.publishSuccessTotal = Counter.builder("exchange_outbox_publish_success_total").register(meterRegistry);
        this.publishFailureTotal = Counter.builder("exchange_outbox_publish_failure_total").register(meterRegistry);
        this.dltTotal = Counter.builder("exchange_outbox_dlt_total").register(meterRegistry);
        Gauge.builder("exchange_outbox_pending", pendingGauge, AtomicLong::get)
                .description("Unpublished, non-dead outbox rows")
                .register(meterRegistry);
        Gauge.builder("exchange_outbox_publish_lag_seconds", lagMillis, v -> v.get() / 1000.0)
                .description("Age of the oldest unpublished outbox row in seconds")
                .register(meterRegistry);
        validateBatchBudget(properties);
    }

    static void validateBatchBudget(OutboxPublisherProperties p) {
        long worstCase = (long) p.batchSize() * (long) p.sendTimeoutSeconds();
        if (worstCase >= p.leaseSeconds()) {
            log.error("ALERT outbox publisher batch budget {}s (batchSize={} * sendTimeout={}s) >= lease {}s: "
                            + "a slow batch can outlive its lease and be re-claimed concurrently",
                    worstCase, p.batchSize(), p.sendTimeoutSeconds(), p.leaseSeconds());
        }
    }

    @Scheduled(fixedDelayString = "${exchange.outbox.publisher.poll-interval-ms:1000}")
    public void publishPending() {
        if (!properties.enabled()) {
            return;
        }
        try {
            List<OutboxMessage> batch = outboxRepository.claimBatch(properties.batchSize(), properties.leaseSeconds());
            updateBacklogGauges();
            if (batch.isEmpty()) {
                return;
            }
            log.debug("Claimed {} outbox messages for publishing", batch.size());

            for (OutboxMessage message : batch) {
                try {
                    publishMessage(message);
                } catch (Exception e) {
                    handlePublishFailure(message, e);
                    continue;
                }
                // Send succeeded. A failed/0-row markPublished must NEVER route to DLT:
                // consumers dedup, so a redelivery is tolerated.
                try {
                    int updated = outboxRepository.markPublished(message.id(), Instant.now(), message.attempts());
                    if (updated == 0) {
                        log.warn("markPublished affected 0 rows for outbox {} (stale claim or already terminal); "
                                + "send succeeded, duplicate delivery tolerated by consumers", message.id());
                    }
                } catch (Exception markError) {
                    log.warn("markPublished failed for outbox {} after successful send; not routing to DLT: {}",
                            message.id(), markError.getMessage(), markError);
                }
                publishSuccessTotal.increment();
                log.debug("Published outbox message {} to topic {}", message.id(), message.topic());
            }
        } catch (Exception e) {
            log.error("Error during outbox publishing cycle", e);
        } finally {
            updateBacklogGauges();
        }
    }

    private void updateBacklogGauges() {
        OutboxRepository.OutboxStats stats = outboxRepository.stats();
        pendingGauge.set(stats.pending());
        long lag = stats.oldestCreatedAt() == null
                ? 0L
                : Math.max(0L, Duration.between(stats.oldestCreatedAt(), Instant.now()).toMillis());
        lagMillis.set(lag);
    }

    private void publishMessage(OutboxMessage message) throws Exception {
        ProducerRecord<String, String> record = new ProducerRecord<>(
                message.topic(), message.key(), message.payloadJson());
        record.headers().add(HEADER_EVENT_ID, message.id().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(HEADER_EVENT_TYPE, message.eventType().getBytes(StandardCharsets.UTF_8));
        record.headers().add(HEADER_OUTBOX_ID, message.id().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(HEADER_SCHEMA_VERSION, SCHEMA_VERSION_1);
        if (message.traceContext() != null) {
            record.headers().add(HEADER_TRACEPARENT, message.traceContext().getBytes(StandardCharsets.UTF_8));
        }
        CompletableFuture<SendResult<String, String>> future = kafkaTemplate.send(record);
        future.get(properties.sendTimeoutSeconds(), TimeUnit.SECONDS);
    }

    private void handlePublishFailure(OutboxMessage message, Exception e) {
        // claimed = attempted: attempts already includes this claim.
        log.warn("Failed to publish outbox message {} (attempt {}/{}): {}",
                message.id(), message.attempts(), properties.maxAttempts(), e.getMessage());
        publishFailureTotal.increment();

        if (message.attempts() >= properties.maxAttempts()) {
            publishToDlt(message, e);
        } else {
            Instant availableAt = Instant.now().plusSeconds(computeBackoffSeconds(message.attempts()));
            int updated = outboxRepository.reschedule(message.id(), availableAt, e.getMessage(), message.attempts());
            if (updated == 0) {
                log.warn("reschedule affected 0 rows for outbox {} (stale claim)", message.id());
            }
        }
    }

    private void publishToDlt(OutboxMessage message, Exception cause) {
        String dltTopic = message.topic() + ".DLT";

        if (message.dltPublishedAt() != null) {
            // A previous cycle already sent to DLT but markDead did not land: never resend.
            try {
                int updated = outboxRepository.markDead(message.id(), Instant.now(), cause.getMessage(), message.attempts());
                if (updated == 1) {
                    dltTotal.increment();
                    log.error("Outbox message {} moved to DLT topic {} (dlt_published_at was set) after {} attempts: {}",
                            message.id(), dltTopic, properties.maxAttempts(), cause.getMessage());
                } else {
                    log.warn("markDead affected 0 rows for outbox {} (already terminal)", message.id());
                }
            } catch (Exception markError) {
                log.error("markDead failed for outbox {} with dlt_published_at set; rescheduling short retry: {}",
                        message.id(), markError.getMessage());
                safeReschedule(message, computeBackoffSeconds(1),
                        "DLT already published; markDead retry failed: " + markError.getMessage());
            }
            return;
        }

        try {
            ProducerRecord<String, String> record = new ProducerRecord<>(dltTopic, message.key(), message.payloadJson());
            record.headers().add(HEADER_EVENT_ID, message.id().toString().getBytes(StandardCharsets.UTF_8));
            record.headers().add(HEADER_EVENT_TYPE, message.eventType().getBytes(StandardCharsets.UTF_8));
            record.headers().add(HEADER_OUTBOX_ID, message.id().toString().getBytes(StandardCharsets.UTF_8));
            record.headers().add(HEADER_SCHEMA_VERSION, SCHEMA_VERSION_1);
            record.headers().add("dlt-original-topic", message.topic().getBytes(StandardCharsets.UTF_8));
            record.headers().add("dlt-error-message", safeBytes(cause.getMessage()));
            if (message.traceContext() != null) {
                record.headers().add(HEADER_TRACEPARENT, message.traceContext().getBytes(StandardCharsets.UTF_8));
            }
            kafkaTemplate.send(record).get(properties.sendTimeoutSeconds(), TimeUnit.SECONDS);
        } catch (Exception dltError) {
            handleDltSendFailure(message, cause, dltError);
            return;
        }

        // DLT send succeeded: FIRST record dlt_published_at, THEN markDead.
        // A crash between them is fine: next cycle sees dlt_published_at and only retries markDead.
        try {
            int marked = outboxRepository.markDltPublished(message.id(), Instant.now(), message.attempts());
            if (marked == 0) {
                log.warn("markDltPublished affected 0 rows for outbox {} (stale claim) after DLT send", message.id());
                return;
            }
            int dead = outboxRepository.markDead(message.id(), Instant.now(), cause.getMessage(), message.attempts());
            if (dead == 1) {
                dltTotal.increment();
            } else {
                log.warn("markDead affected 0 rows for outbox {} after DLT send (already terminal)", message.id());
            }
            log.error("Outbox message {} moved to DLT topic {} after {} attempts: {}",
                    message.id(), dltTopic, properties.maxAttempts(), cause.getMessage());
        } catch (Exception markError) {
            log.error("Failed to record DLT outcome for outbox {} after DLT send; will retry: {}",
                    message.id(), markError.getMessage());
            safeReschedule(message, computeBackoffSeconds(1),
                    "DLT send outcome recording failed: " + markError.getMessage());
        }
    }

    private void handleDltSendFailure(OutboxMessage message, Exception cause, Exception dltError) {
        String error = "DLT publish failed: " + dltError.getMessage() + "; cause: " + cause.getMessage();
        int newDltAttempts;
        try {
            newDltAttempts = outboxRepository.incrementDltAttempts(message.id(), message.attempts(), error);
        } catch (Exception incError) {
            log.error("Failed to increment dlt_attempts for outbox {}; rescheduling short retry: {}",
                    message.id(), incError.getMessage());
            safeReschedule(message, computeBackoffSeconds(1), error);
            return;
        }
        if (newDltAttempts < 0) {
            log.warn("incrementDltAttempts affected 0 rows for outbox {} (stale claim)", message.id());
            return;
        }
        if (newDltAttempts > MAX_DLT_ATTEMPTS) {
            String terminalError = "DLT exhausted after " + newDltAttempts + " DLT attempts (max " + MAX_DLT_ATTEMPTS + "): " + error;
            try {
                int dead = outboxRepository.markDead(message.id(), Instant.now(), terminalError, message.attempts());
                if (dead == 1) {
                    dltTotal.increment();
                }
            } catch (Exception markError) {
                log.error("ALERT outbox {} DLT exhausted but markDead failed: {}", message.id(), markError.getMessage());
                safeReschedule(message, computeBackoffSeconds(newDltAttempts), terminalError);
                return;
            }
            log.error("ALERT outbox {} DLT exhausted (dlt_attempts={} > max {}); row terminally dead. originalError={}",
                    message.id(), newDltAttempts, MAX_DLT_ATTEMPTS, cause.getMessage());
            return;
        }
        int updated = outboxRepository.reschedule(message.id(),
                Instant.now().plusSeconds(computeBackoffSeconds(newDltAttempts)), error, message.attempts());
        if (updated == 0) {
            log.warn("reschedule affected 0 rows for outbox {} (stale claim) after DLT failure", message.id());
        }
        log.error("Failed to publish outbox message {} to DLT (dlt_attempts={}/{}), will retry: {}",
                message.id(), newDltAttempts, MAX_DLT_ATTEMPTS, dltError.getMessage());
    }

    private void safeReschedule(OutboxMessage message, long delaySeconds, String error) {
        try {
            outboxRepository.reschedule(message.id(), Instant.now().plusSeconds(delaySeconds), error, message.attempts());
        } catch (Exception e) {
            log.error("Failed to reschedule outbox {}: {}", message.id(), e.getMessage(), e);
        }
    }

    /** delay = min(300s, 5s * 2^(attempts-1)) + jitter(0..delay/2). Independent of lease. */
    static long computeBackoffSeconds(int attempts) {
        int a = Math.max(1, attempts);
        long base;
        if (a > 30) {
            base = BACKOFF_MAX_SECONDS;
        } else {
            base = Math.min(BACKOFF_MAX_SECONDS, BACKOFF_BASE_SECONDS * (1L << (a - 1)));
        }
        long jitter = base <= 1 ? 0 : ThreadLocalRandom.current().nextLong(0, base / 2 + 1);
        return base + jitter;
    }

    private static byte[] safeBytes(String value) {
        if (value == null) return new byte[0];
        String truncated = value.length() > 500 ? value.substring(0, 500) : value;
        return truncated.getBytes(StandardCharsets.UTF_8);
    }
}
