package io.lolance.exchange.infrastructure.messaging;

import io.lolance.exchange.domain.model.OutboxMessage;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for the transactional outbox Kafka publisher:
 * successful publish, dead-letter after max attempts, and Kafka headers.
 */
class OutboxKafkaPublisherTest {

    private OutboxRepository repo;
    private KafkaTemplate<String, String> kafka;
    private OutboxKafkaPublisher pub;

    @BeforeEach
    void setUp() {
        repo = mock(OutboxRepository.class);
        kafka = mock(KafkaTemplate.class);
        OutboxPublisherProperties props = new OutboxPublisherProperties(10, 30, 1, 10, 1000, true);
        pub = new OutboxKafkaPublisher(repo, kafka, props, new SimpleMeterRegistry());
    }

    @Test
    void publishSuccess_marksPublished() throws Exception {
        UUID id = UUID.randomUUID();
        OutboxMessage msg = new OutboxMessage(
                id, "trades", "STONKS", "TradeExecuted", "{}", "traceparent",
                Instant.now(), null, 1, Instant.now(), null, null);
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg));
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        pub.publishPending();

        verify(repo).markPublished(eq(id), any());
        verify(repo, never()).markDead(any(), any(), any());
    }

    @Test
    void publishFailure_deadLetterAfterMaxAttempts() throws Exception {
        UUID id = UUID.randomUUID();
        OutboxMessage msg = new OutboxMessage(
                id, "trades", "STONKS", "TradeExecuted", "{}", null,
                Instant.now(), null, 1, Instant.now(), null, null);
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg));
                // First send (original topic) fails, second send (DLT) succeeds.
        when(kafka.send(any(ProducerRecord.class)))
                .thenAnswer(inv -> {
                    ProducerRecord<String, String> rec = inv.getArgument(0);
                    if (rec.topic().endsWith(".DLT")) {
                        return CompletableFuture.completedFuture(mock(SendResult.class));
                    }
                    return CompletableFuture.failedFuture(new RuntimeException("broker down"));
                });

        pub.publishPending();

        verify(repo).markDead(eq(id), any(), anyString());
        verify(repo, never()).markPublished(any(), any());
    }

    @Test
    void publishMessage_addsEventIdAndTraceparentHeaders() throws Exception {
        UUID id = UUID.randomUUID();
        OutboxMessage msg = new OutboxMessage(
                id, "trades", "STONKS", "TradeExecuted", "{}", "00-traceid-spanid-01",
                Instant.now(), null, 1, Instant.now(), null, null);
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg));
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        pub.publishPending();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> captor =
                ArgumentCaptor.forClass((Class) ProducerRecord.class);
        verify(kafka).send(captor.capture());
        RecordHeaders headers = (RecordHeaders) captor.getValue().headers();
        assertThat(headers.lastHeader("event-id").value()).isEqualTo(id.toString().getBytes());
        assertThat(headers.lastHeader("traceparent").value()).isEqualTo("00-traceid-spanid-01".getBytes());
    }
}
