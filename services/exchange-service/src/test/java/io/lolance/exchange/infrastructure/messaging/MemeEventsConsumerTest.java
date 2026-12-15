package io.lolance.exchange.infrastructure.messaging;

import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.MemeEventService;
import io.lolance.exchange.infrastructure.persistence.ProcessedEventsRepository;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MemeEventsConsumerTest {

    private MemeEventService service;
    private ProcessedEventsRepository processed;
    private Acknowledgment ack;
    private MemeEventsConsumer consumer;
    private UUID eventId;

    @BeforeEach
    void setUp() {
        service = mock(MemeEventService.class);
        processed = mock(ProcessedEventsRepository.class);
        ack = mock(Acknowledgment.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            TransactionCallback<Object> cb = inv.getArgument(0);
            return cb.doInTransaction(mock(TransactionStatus.class));
        });
        eventId = UUID.randomUUID();
        consumer = new MemeEventsConsumer(JsonMapper.builder().build(), service, processed, tx);
        when(processed.tryRecord(any(), anyString(), anyInt(), anyLong(), any())).thenReturn(true);
    }

    private String listedPayload(UUID eid, Integer schemaVersion) {
        return """
                {"eventId":"%s","occurredAt":"2026-01-01T00:00:00Z","schemaVersion":%s,"memeId":"%s","ticker":"STONKS","title":"t","imageUrl":null,"tags":[],"initialPriceMinor":100,"totalShares":1000}
                """.formatted(eid, schemaVersion == null ? "null" : schemaVersion, UUID.randomUUID());
    }

    private ConsumerRecord<String, String> record(String payload, String eventType, UUID eidHeader) {
        ConsumerRecord<String, String> rec = new ConsumerRecord<>("memes", 0, 0L, "STONKS", payload);
        RecordHeaders headers = (RecordHeaders) rec.headers();
        if (eventType != null) headers.add("event-type", eventType.getBytes(StandardCharsets.UTF_8));
        if (eidHeader != null) headers.add("event-id", eidHeader.toString().getBytes(StandardCharsets.UTF_8));
        return rec;
    }

    @Test
    void happyPath_serviceCalledAck() {
        consumer.onMessage(record(listedPayload(eventId, 1), "MemeListed", eventId), ack);
        verify(service).handleMemeListed(any());
        verify(ack).acknowledge();
    }

    @Test
    void payloadEventIdFallbackWhenHeaderAbsent() {
        consumer.onMessage(record(listedPayload(eventId, 1), "MemeListed", null), ack);
        verify(processed).tryRecord(eq(eventId), anyString(), anyInt(), anyLong(), any());
        verify(service).handleMemeListed(any());
        verify(ack).acknowledge();
    }

    @Test
    void unknownType_permanentNoAck() {
        assertThatThrownBy(() -> consumer.onMessage(record(listedPayload(eventId, 1), "SomethingElse", eventId), ack))
                .isInstanceOf(PermanentMemeEventException.class);
        verify(service, never()).handleMemeListed(any());
        verify(ack, never()).acknowledge();
    }

    @Test
    void missingEventTypeHeader_permanentNoInferenceNoAck() {
        // Payload looks inferable, but header absence is permanent.
        assertThatThrownBy(() -> consumer.onMessage(record(listedPayload(eventId, 1), null, eventId), ack))
                .isInstanceOf(PermanentMemeEventException.class);
        verify(service, never()).handleMemeListed(any());
        verify(ack, never()).acknowledge();
    }

    @Test
    void schemaVersion2_permanentNoAck() {
        assertThatThrownBy(() -> consumer.onMessage(record(listedPayload(eventId, 2), "MemeListed", eventId), ack))
                .isInstanceOf(PermanentMemeEventException.class);
        verify(processed, never()).tryRecord(any(), anyString(), anyInt(), anyLong(), any());
        verify(ack, never()).acknowledge();
    }

    @Test
    void duplicateEventId_serviceNotCalledSecondTimeAckYes() {
        when(processed.tryRecord(any(), anyString(), anyInt(), anyLong(), any())).thenReturn(false);
        consumer.onMessage(record(listedPayload(eventId, 1), "MemeListed", eventId), ack);
        verify(service, never()).handleMemeListed(any());
        verify(ack).acknowledge();
    }

    @Test
    void missingBothEventIds_permanent() {
        String payload = "{\"eventId\":null,\"occurredAt\":\"2026-01-01T00:00:00Z\",\"schemaVersion\":1,\"memeId\":\"" + UUID.randomUUID() + "\",\"ticker\":\"STONKS\",\"title\":\"t\",\"imageUrl\":null,\"tags\":[],\"initialPriceMinor\":100,\"totalShares\":1000}";
        assertThatThrownBy(() -> consumer.onMessage(record(payload, "MemeListed", null), ack))
                .isInstanceOf(PermanentMemeEventException.class);
        verify(ack, never()).acknowledge();
    }

    @Test
    void api4xx_wrappedPermanent() {
        doThrow(new ApiException(HttpStatus.CONFLICT, "TICKER_ALREADY_EXISTS", "conflict"))
                .when(service).handleMemeListed(any());
        assertThatThrownBy(() -> consumer.onMessage(record(listedPayload(eventId, 1), "MemeListed", eventId), ack))
                .isInstanceOf(PermanentMemeEventException.class);
        verify(ack, never()).acknowledge();
    }

    @Test
    void api5xx_originalPropagatesNotPermanent() {
        ApiException ex = new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "boom");
        doThrow(ex).when(service).handleMemeListed(any());
        assertThatThrownBy(() -> consumer.onMessage(record(listedPayload(eventId, 1), "MemeListed", eventId), ack))
                .isSameAs(ex);
        verify(ack, never()).acknowledge();
    }

    @Test
    void jacksonParseFailure_permanent() {
        assertThatThrownBy(() -> consumer.onMessage(record("{not json", "MemeListed", eventId), ack))
                .isInstanceOf(PermanentMemeEventException.class);
        verify(processed, never()).tryRecord(any(), anyString(), anyInt(), anyLong(), any());
        verify(ack, never()).acknowledge();
    }
}
