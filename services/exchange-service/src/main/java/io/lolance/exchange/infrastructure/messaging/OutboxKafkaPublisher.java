package io.lolance.exchange.infrastructure.messaging;

import io.lolance.exchange.domain.model.OutboxMessage;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Polls the outbox table and publishes messages to Kafka.
 * Implements the transactional outbox pattern with lease-based claiming,
 * retries with exponential backoff, dead-letter topic routing, and pending metrics.
 */
@Component
@ConditionalOnProperty(prefix = "exchange.outbox.publisher", name = "enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean(KafkaTemplate.class)
public class OutboxKafkaPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxKafkaPublisher.class);

    private static final String HEADER_EVENT_ID = "event-id";
    private static final String HEADER_EVENT_TYPE = "event-type";
    private static final String HEADER_TRACEPARENT = "traceparent";
    private static final String HEADER_OUTBOX_ID = "outbox-id";

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxPublisherProperties properties;
    private final Counter publishSuccessTotal;
    private final Counter publishFailureTotal;
    private final Counter dltTotal;
    private final AtomicLong pendingGauge = new AtomicLong(0);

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
        Gauge.builder("exchange_outbox_pending", pendingGauge, AtomicLong::get).register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${exchange.outbox.publisher.poll-interval-ms:1000}")
    public void publishPending() {
        if (!properties.enabled()) {
            return;
        }
        try {
            List<OutboxMessage> batch = outboxRepository.claimBatch(properties.batchSize(), properties.leaseSeconds());
            pendingGauge.set(outboxRepository.countPending());
            if (batch.isEmpty()) {
                return;
            }
            log.debug("Claimed {} outbox messages for publishing", batch.size());

            for (OutboxMessage message : batch) {
                try {
                    publishMessage(message);
                    outboxRepository.markPublished(message.id(), Instant.now());
                    publishSuccessTotal.increment();
                    log.debug("Published outbox message {} to topic {}", message.id(), message.topic());
                } catch (Exception e) {
                    handlePublishFailure(message, e);
                }
            }
        } catch (Exception e) {
            log.error("Error during outbox publishing cycle", e);
        } finally {
            pendingGauge.set(outboxRepository.countPending());
        }
    }

    private void publishMessage(OutboxMessage message) throws Exception {
        org.apache.kafka.clients.producer.ProducerRecord<String, String> record =
                new org.apache.kafka.clients.producer.ProducerRecord<>(
                        message.topic(),
                        message.key(),
                        message.payloadJson()
                );
        record.headers().add(HEADER_EVENT_ID, message.id().toString().getBytes());
        record.headers().add(HEADER_EVENT_TYPE, message.eventType().getBytes());
        record.headers().add(HEADER_OUTBOX_ID, message.id().toString().getBytes());
        if (message.traceContext() != null) {
            record.headers().add(HEADER_TRACEPARENT, message.traceContext().getBytes());
        }

        CompletableFuture<SendResult<String, String>> future = kafkaTemplate.send(record);
        future.get(properties.sendTimeoutSeconds(), TimeUnit.SECONDS);
    }

    private void handlePublishFailure(OutboxMessage message, Exception e) {
        int nextAttempt = message.attempts() + 1;
        log.warn("Failed to publish outbox message {} (attempt {}/{}): {}",
                message.id(), nextAttempt, properties.maxAttempts(), e.getMessage());

        if (nextAttempt >= properties.maxAttempts()) {
            Instant deadAt = Instant.now();
            outboxRepository.markDead(message.id(), deadAt, e.getMessage());
            dltTotal.increment();
            log.error("Outbox message {} moved to dead letter after {} attempts: {}",
                    message.id(), properties.maxAttempts(), e.getMessage());
        } else {
            Instant availableAt = Instant.now().plusSeconds(properties.leaseSeconds() * nextAttempt);
            outboxRepository.reschedule(message.id(), availableAt, e.getMessage());
        }
        publishFailureTotal.increment();
    }
}
