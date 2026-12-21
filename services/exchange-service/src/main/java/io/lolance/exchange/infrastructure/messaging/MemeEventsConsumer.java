package io.lolance.exchange.infrastructure.messaging;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.MemeEventService;
import io.lolance.exchange.infrastructure.persistence.ProcessedEventsRepository;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

@Component
@ConditionalOnProperty(prefix = "exchange.kafka", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MemeEventsConsumer {
    private static final Logger log = LoggerFactory.getLogger(MemeEventsConsumer.class);

    private final ObjectMapper objectMapper;
    private final MemeEventService memeEventService;
    private final ProcessedEventsRepository processedEventsRepository;
    private final TransactionTemplate transactionTemplate;

    public MemeEventsConsumer(ObjectMapper objectMapper, MemeEventService memeEventService,
                              ProcessedEventsRepository processedEventsRepository,
                              TransactionTemplate transactionTemplate) {
        this.objectMapper = objectMapper;
        this.memeEventService = memeEventService;
        this.processedEventsRepository = processedEventsRepository;
        this.transactionTemplate = transactionTemplate;
    }

    @KafkaListener(topics = "${exchange.kafka.memes-topic:MEME_PUBLISH}", groupId = "${spring.kafka.consumer.group-id:exchange-service}")
    public void onMessage(ConsumerRecord<String, String> record, Acknowledgment ack) {
        try {
            process(record);
            ack.acknowledge();
        } catch (PermanentMemeEventException e) {
            log.error("Permanent failure for memes event topic={} partition={} offset={}: {}",
                    record.topic(), record.partition(), record.offset(), e.getMessage(), e);
            throw e;
        } catch (ApiException e) {
            if (e.status() != null && e.status().is4xxClientError()) {
                throw new PermanentMemeEventException("Permanent 4xx from MemeEventService: " + e.getMessage(), e);
            }
            log.error("Retryable failure for memes event topic={} partition={} offset={}: {}",
                    record.topic(), record.partition(), record.offset(), e.getMessage(), e);
            throw e;
        } catch (JacksonException e) {
            throw new PermanentMemeEventException("Permanent Jackson parse failure: " + e.getMessage(), e);
        }
        // Any other RuntimeException (DataAccessException, transient DB, ...) propagates
        // as-is for DefaultErrorHandler retry -> DLT. Never ack in any failure path.
    }

    private void process(ConsumerRecord<String, String> record) {
        String eventType = header(record, "event-type");
        if (eventType == null || eventType.isBlank()) {
            throw new PermanentMemeEventException("Missing event-type header (no inference)");
        }
        eventType = eventType.trim();
        if (!eventType.equals("MemeListed") && !eventType.equals("MemeDelisted")) {
            throw new PermanentMemeEventException("Unknown event-type: " + eventType);
        }

        // Parse + validate BEFORE the dedup transaction.
        MemeListedEvent listed = null;
        MemeDelistedEvent delisted = null;
        UUID payloadEventId;
        try {
            if (eventType.equals("MemeListed")) {
                listed = objectMapper.readValue(record.value(), MemeListedEvent.class);
                if (listed == null || listed.schemaVersion() == null || listed.schemaVersion() != 1) {
                    throw new PermanentMemeEventException("Unsupported schemaVersion: " + (listed == null ? null : listed.schemaVersion()));
                }
                payloadEventId = listed.eventId();
            } else {
                delisted = objectMapper.readValue(record.value(), MemeDelistedEvent.class);
                if (delisted == null || delisted.schemaVersion() == null || delisted.schemaVersion() != 1) {
                    throw new PermanentMemeEventException("Unsupported schemaVersion: " + (delisted == null ? null : delisted.schemaVersion()));
                }
                payloadEventId = delisted.eventId();
            }
        } catch (JacksonException e) {
            throw new PermanentMemeEventException("Jackson parse failure: " + e.getMessage(), e);
        }

        UUID eventId = resolveEventId(record, payloadEventId);
        UUID effectiveId = eventId;
        MemeListedEvent listedFinal = listed;
        MemeDelistedEvent delistedFinal = delisted;

        // Dedup row + effect commit atomically: service @Transactional joins via REQUIRED.
        Boolean recorded = transactionTemplate.execute(status -> {
            boolean first = processedEventsRepository.tryRecord(
                    effectiveId, record.topic(), record.partition(), record.offset(), Instant.now());
            if (!first) {
                return false;
            }
            if (listedFinal != null) {
                memeEventService.handleMemeListed(listedFinal);
            } else {
                memeEventService.handleMemeDelisted(delistedFinal);
            }
            return true;
        });
        if (Boolean.FALSE.equals(recorded)) {
            log.info("Duplicate memes event eventId={} topic={} partition={} offset={} skipped",
                    effectiveId, record.topic(), record.partition(), record.offset());
        } else {
            log.info("Consumed {} eventId={} partition={} offset={}",
                    eventType, effectiveId, record.partition(), record.offset());
        }
    }

    private UUID resolveEventId(ConsumerRecord<String, String> record, UUID payloadEventId) {
        String headerId = header(record, "event-id");
        if (headerId != null && !headerId.isBlank()) {
            try {
                return UUID.fromString(headerId.trim());
            } catch (IllegalArgumentException e) {
                throw new PermanentMemeEventException("Invalid event-id header: " + headerId, e);
            }
        }
        if (payloadEventId != null) {
            return payloadEventId;
        }
        throw new PermanentMemeEventException("Missing event-id header and payload eventId");
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header h = record.headers().lastHeader(name);
        if (h == null || h.value() == null) return null;
        return new String(h.value(), StandardCharsets.UTF_8);
    }
}
