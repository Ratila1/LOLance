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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OutboxKafkaPublisherTest {

    private OutboxRepository repo;
    private KafkaTemplate<String, String> kafka;
    private OutboxKafkaPublisher pub;

    @BeforeEach
    void setUp() {
        repo = mock(OutboxRepository.class);
        when(repo.stats()).thenReturn(new OutboxRepository.OutboxStats(0, null));
        kafka = mock(KafkaTemplate.class);
        pub = publisher(1);
    }

    private OutboxKafkaPublisher publisher(int maxAttempts) {
        OutboxPublisherProperties props = new OutboxPublisherProperties(10, 30, maxAttempts, 10, 1000, true);
        return new OutboxKafkaPublisher(repo, kafka, props, new SimpleMeterRegistry());
    }

    private OutboxMessage msg(UUID id, int attempts) {
        return msg(id, attempts, 0, null);
    }

    private OutboxMessage msg(UUID id, int attempts, int dltAttempts, Instant dltPublishedAt) {
        return new OutboxMessage(id, "trades", "STONKS", "TradeExecuted", "{}", null,
                Instant.now(), null, attempts, Instant.now(), null, null, dltAttempts, dltPublishedAt);
    }

    private void stubPrimarySuccess() {
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
    }

    private void stubPrimaryFailDltSuccess() {
        when(kafka.send(any(ProducerRecord.class)))
                .thenAnswer(inv -> {
                    ProducerRecord<String, String> rec = inv.getArgument(0);
                    if (rec.topic().endsWith(".DLT")) {
                        return CompletableFuture.completedFuture(mock(SendResult.class));
                    }
                    return CompletableFuture.failedFuture(new RuntimeException("broker down"));
                });
    }

    @Test
    void publishSuccess_marksPublished() throws Exception {
        UUID id = UUID.randomUUID();
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 1)));
        stubPrimarySuccess();
        when(repo.markPublished(eq(id), any(), eq(1))).thenReturn(1);

        pub.publishPending();

        verify(repo).markPublished(eq(id), any(), eq(1));
        verify(repo, never()).markDead(any(), any(), any(), anyInt());
    }

    @Test
    void publishFailure_deadLetterAfterMaxAttempts() throws Exception {
        // Seed attempts=1, max=1: claimed==attempted, first failure goes to DLT.
        UUID id = UUID.randomUUID();
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 1)));
        stubPrimaryFailDltSuccess();
        when(repo.markDltPublished(eq(id), any(), eq(1))).thenReturn(1);
        when(repo.markDead(eq(id), any(), anyString(), eq(1))).thenReturn(1);

        pub.publishPending();

        verify(repo).markDltPublished(eq(id), any(), eq(1));
        verify(repo).markDead(eq(id), any(), anyString(), eq(1));
        verify(repo, never()).markPublished(any(), any(), anyInt());
        verify(repo, never()).reschedule(any(), any(), any(), anyInt());
    }

    @Test
    void attemptsSequence_max3_rescheduleRescheduleDlt() {
        OutboxKafkaPublisher p3 = publisher(3);
        UUID id = UUID.randomUUID();
        stubPrimaryFailDltSuccess();
        when(repo.markDltPublished(eq(id), any(), eq(3))).thenReturn(1);
        when(repo.markDead(eq(id), any(), anyString(), eq(3))).thenReturn(1);
        when(repo.reschedule(eq(id), any(), anyString(), anyInt())).thenReturn(1);

        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 1)));
        p3.publishPending();
        verify(repo).reschedule(eq(id), any(), anyString(), eq(1));
        verify(repo, never()).markDead(any(), any(), any(), anyInt());

        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 2)));
        p3.publishPending();
        verify(repo).reschedule(eq(id), any(), anyString(), eq(2));
        verify(repo, never()).markDead(any(), any(), any(), anyInt());

        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 3)));
        p3.publishPending();
        verify(repo).markDead(eq(id), any(), anyString(), eq(3));
    }

    @Test
    void successAfterFailures_marksPublishedOnce() {
        OutboxKafkaPublisher p5 = publisher(5);
        UUID id = UUID.randomUUID();
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 2)));
        stubPrimarySuccess();
        when(repo.markPublished(eq(id), any(), eq(2))).thenReturn(1);

        p5.publishPending();

        verify(repo, times(1)).markPublished(eq(id), any(), eq(2));
        verify(repo, never()).markDead(any(), any(), any(), anyInt());
    }

    @Test
    void markPublishedReturnsZero_noDltNoException() {
        UUID id = UUID.randomUUID();
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 1)));
        stubPrimarySuccess();
        when(repo.markPublished(eq(id), any(), eq(1))).thenReturn(0);

        pub.publishPending();

        verify(repo, never()).markDead(any(), any(), any(), anyInt());
        verify(repo, never()).markDltPublished(any(), any(), anyInt());
        verify(repo, never()).reschedule(any(), any(), any(), anyInt());
        // Only primary send, never a DLT send
        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass((Class) ProducerRecord.class);
        verify(kafka, atLeastOnce()).send(captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(r -> assertThat(r.topic()).doesNotEndWith(".DLT"));
    }

    @Test
    void dltSendFails_incrementsDltAttemptsNotMarkDead() {
        UUID id = UUID.randomUUID();
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 1)));
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
        when(repo.incrementDltAttempts(eq(id), eq(1), anyString())).thenReturn(1);
        when(repo.reschedule(eq(id), any(), anyString(), eq(1))).thenReturn(1);

        pub.publishPending();

        verify(repo).incrementDltAttempts(eq(id), eq(1), anyString());
        verify(repo).reschedule(eq(id), any(), anyString(), eq(1));
        verify(repo, never()).markDead(any(), any(), any(), anyInt());
    }

    @Test
    void dltAttemptsExceedCap_terminalMarkDead() {
        UUID id = UUID.randomUUID();
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 1)));
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
        when(repo.incrementDltAttempts(eq(id), eq(1), anyString())).thenReturn(6);
        when(repo.markDead(eq(id), any(), anyString(), eq(1))).thenReturn(1);

        pub.publishPending();

        ArgumentCaptor<String> err = ArgumentCaptor.forClass(String.class);
        verify(repo).markDead(eq(id), any(), err.capture(), eq(1));
        assertThat(err.getValue()).contains("DLT exhausted");
    }

    @Test
    void dltAlreadyPublished_noSecondDltSendOnlyMarkDead() {
        UUID id = UUID.randomUUID();
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg(id, 1, 1, Instant.now())));
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
        when(repo.markDead(eq(id), any(), anyString(), eq(1))).thenReturn(1);

        pub.publishPending();

        verify(repo).markDead(eq(id), any(), anyString(), eq(1));
        // Only the primary attempt was sent; no DLT-topic send.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass((Class) ProducerRecord.class);
        verify(kafka, atLeastOnce()).send(captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(r -> assertThat(r.topic()).doesNotEndWith(".DLT"));
    }

    @Test
    void backoff_exponentialWithCap() {
        assertThat(OutboxKafkaPublisher.computeBackoffSeconds(1)).isBetween(5L, 7L);
        assertThat(OutboxKafkaPublisher.computeBackoffSeconds(2)).isBetween(10L, 15L);
        assertThat(OutboxKafkaPublisher.computeBackoffSeconds(10)).isBetween(300L, 450L);
        assertThat(OutboxKafkaPublisher.computeBackoffSeconds(100)).isBetween(300L, 450L);
    }

    @Test
    void publishMessage_addsEventIdAndTraceparentHeaders() throws Exception {
        UUID id = UUID.randomUUID();
        OutboxMessage msg = new OutboxMessage(
                id, "trades", "STONKS", "TradeExecuted", "{}", "00-traceid-spanid-01",
                Instant.now(), null, 1, Instant.now(), null, null, 0, null);
        when(repo.claimBatch(10, 30)).thenReturn(List.of(msg));
        stubPrimarySuccess();
        when(repo.markPublished(eq(id), any(), eq(1))).thenReturn(1);

        pub.publishPending();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> captor =
                ArgumentCaptor.forClass((Class) ProducerRecord.class);
        verify(kafka).send(captor.capture());
        RecordHeaders headers = (RecordHeaders) captor.getValue().headers();
        assertThat(headers.lastHeader("event-id").value()).isEqualTo(id.toString().getBytes());
        assertThat(headers.lastHeader("traceparent").value()).isEqualTo("00-traceid-spanid-01".getBytes());
        assertThat(headers.lastHeader("schema-version").value()).isEqualTo("1".getBytes());
    }
}
