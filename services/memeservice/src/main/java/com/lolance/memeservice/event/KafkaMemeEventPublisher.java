package com.lolance.memeservice.event;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Slf4j
@Component
public class KafkaMemeEventPublisher implements MemeEventPublisher {

    private static final String HEADER_EVENT_TYPE = "event-type";
    private static final String HEADER_OUTBOX_EVENT_TYPE = "event_type";
    private static final String HEADER_EVENT_ID = "id";
    private static final String HEADER_EVENT_ID_KEBAB = "event-id";
    private static final String HEADER_SCHEMA_VERSION = "schema-version";
    private static final String HEADER_TRACEPARENT = "traceparent";

    private final ObjectProvider<KafkaTemplate<String, String>> kafkaTemplateProvider;
    private final ObjectMapper objectMapper;
    private final boolean kafkaEnabled;
    private final ObjectProvider<Tracer> tracerProvider;

    public KafkaMemeEventPublisher(
        ObjectProvider<KafkaTemplate<String, String>> kafkaTemplateProvider,
        ObjectMapper objectMapper,
        boolean kafkaEnabled
    ) {
        this(kafkaTemplateProvider, objectMapper, kafkaEnabled, null);
    }

    @Autowired
    public KafkaMemeEventPublisher(
        ObjectProvider<KafkaTemplate<String, String>> kafkaTemplateProvider,
        ObjectMapper objectMapper,
        @Value("${meme.kafka.enabled:false}") boolean kafkaEnabled,
        ObjectProvider<Tracer> tracerProvider
    ) {
        this.kafkaTemplateProvider = kafkaTemplateProvider;
        this.objectMapper = objectMapper;
        this.kafkaEnabled = kafkaEnabled;
        this.tracerProvider = tracerProvider;
    }

    @Override
    public void publishMemeListed(MemeListed event) {
        send(KafkaTopics.MEMES, event.ticker(), event);
    }

    @Override
    public void publishMemeDelisted(MemeDelisted event) {
        send(KafkaTopics.MEMES, event.ticker(), event);
    }

    @Override
    public void publishHypeEvent(HypeEvent event) {
        send(KafkaTopics.HYPE, event.ticker(), event);
    }

    @Override
    public void publishNewsPublished(NewsPublished event) {
        String key = event.ticker() != null ? event.ticker() : event.newsId().toString();
        send(KafkaTopics.NEWS, key, event);
    }

    private void send(String topic, String key, MemexEvent event) {
        if (!kafkaEnabled) {
            log.debug("Kafka publishing disabled; skipping eventType={} topic={} key={}",
                event.eventType(), topic, key);
            return;
        }
        KafkaTemplate<String, String> kafkaTemplate = kafkaTemplateProvider.getIfAvailable();
        if (kafkaTemplate == null) {
            log.warn("KafkaTemplate bean is unavailable; skipping eventType={} topic={} key={}",
                event.eventType(), topic, key);
            return;
        }

        String payload;
        try {
            payload = objectMapper.writeValueAsString(event);
        } catch (JacksonException ex) {
            log.error("Failed to serialize eventType={} eventId={}", event.eventType(), event.eventId(), ex);
            return;
        }

        ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, payload);
        byte[] eventIdBytes = event.eventId().toString().getBytes(StandardCharsets.UTF_8);
        record.headers().add(new RecordHeader(HEADER_EVENT_ID, eventIdBytes));
        record.headers().add(new RecordHeader(HEADER_EVENT_ID_KEBAB, eventIdBytes));
        record.headers().add(new RecordHeader(HEADER_EVENT_TYPE, event.eventType().getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader(HEADER_OUTBOX_EVENT_TYPE, event.eventType().getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader(
            HEADER_SCHEMA_VERSION,
            String.valueOf(event.schemaVersion()).getBytes(StandardCharsets.UTF_8)
        ));
        record.headers().add(new RecordHeader(
            HEADER_TRACEPARENT,
            resolveTraceparent().getBytes(StandardCharsets.UTF_8)
        ));

        kafkaTemplate.send(record).whenComplete((result, ex) -> {
            if (ex != null) {
                log.error("Failed to publish eventType={} topic={} key={}", event.eventType(), topic, key, ex);
            } else {
                log.debug("Published eventType={} topic={} key={} offset={}",
                    event.eventType(), topic, key, result.getRecordMetadata().offset());
            }
        });
    }

    private String resolveTraceparent() {
        Tracer tracer = tracerProvider != null ? tracerProvider.getIfAvailable() : null;
        if (tracer != null) {
            Span currentSpan = tracer.currentSpan();
            if (currentSpan != null) {
                TraceContext ctx = currentSpan.context();
                if (ctx != null && ctx.traceId() != null && ctx.spanId() != null) {
                    String flags = Boolean.TRUE.equals(ctx.sampled()) ? "01" : "00";
                    return "00-" + ctx.traceId() + "-" + ctx.spanId() + "-" + flags;
                }
            }
        }
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String spanId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return "00-" + traceId + "-" + spanId + "-01";
    }
}
