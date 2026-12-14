package io.lolance.exchange.infrastructure.messaging;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.lolance.exchange.application.core.MemeEventService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
@ConditionalOnProperty(prefix = "exchange.kafka", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MemeEventsConsumer {
    private static final Logger log = LoggerFactory.getLogger(MemeEventsConsumer.class);

    private final ObjectMapper objectMapper;
    private final MemeEventService memeEventService;

    public MemeEventsConsumer(ObjectMapper objectMapper, MemeEventService memeEventService) {
        this.objectMapper = objectMapper;
        this.memeEventService = memeEventService;
    }

    @KafkaListener(topics = "${exchange.kafka.memes-topic:memes}", groupId = "${spring.kafka.consumer.group-id:exchange-service}")
    public void onMessage(ConsumerRecord<String, String> record, Acknowledgment ack) {
        String eventType = header(record, "event-type");
        if (eventType == null || eventType.isBlank()) {
            eventType = inferEventType(record.value());
        }
        try {
            switch (eventType) {
                case "MemeListed" -> {
                    MemeListedEvent event = objectMapper.readValue(record.value(), MemeListedEvent.class);
                    memeEventService.handleMemeListed(event);
                    log.info("Consumed MemeListed memeId={} ticker={} partition={} offset={}",
                            event.memeId(), event.ticker(), record.partition(), record.offset());
                }
                case "MemeDelisted" -> {
                    MemeDelistedEvent event = objectMapper.readValue(record.value(), MemeDelistedEvent.class);
                    memeEventService.handleMemeDelisted(event);
                    log.info("Consumed MemeDelisted memeId={} ticker={} partition={} offset={}",
                            event.memeId(), event.ticker(), record.partition(), record.offset());
                }
                default -> log.debug("Ignoring unknown memes event-type={} partition={} offset={}", eventType, record.partition(), record.offset());
            }
            ack.acknowledge();
        } catch (Exception e) {
            // Do not ack: let container error handler/retry policy handle. For now rethrow to fail the record.
            log.error("Failed to process memes event eventType={} key={} partition={} offset={}: {}",
                    eventType, record.key(), record.partition(), record.offset(), e.getMessage(), e);
            throw e instanceof RuntimeException re ? re : new RuntimeException(e);
        }
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header h = record.headers().lastHeader(name);
        if (h == null || h.value() == null) return null;
        return new String(h.value(), StandardCharsets.UTF_8);
    }

    private String inferEventType(String payload) {
        try {
            JsonNode node = objectMapper.readTree(payload);
            // Fallback heuristic: delist has reason; listed has initialPriceMinor.
            if (node.has("reason") && node.has("ticker")) return "MemeDelisted";
            if (node.has("initialPriceMinor") && node.has("ticker")) return "MemeListed";
        } catch (Exception ignored) {
        }
        return "unknown";
    }
}
