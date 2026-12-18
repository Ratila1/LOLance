package io.lolance.notification.config;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.type.TypeFactory;
import io.lolance.contracts.Topics;
import io.lolance.contracts.events.NewsPublished;
import io.lolance.contracts.events.TradeExecuted;
import org.apache.kafka.common.header.Headers;

import java.nio.charset.StandardCharsets;

/**
 * Resolves the JSON target type for consumed Kafka records without relying on Spring type headers.
 * The event type comes from the {@code event-type} header, with the topic as a fallback so that
 * malformed payloads without headers still reach the error handler.
 */
public final class KafkaEventTypeResolver {

    private static final TypeFactory TYPES = TypeFactory.defaultInstance();

    private KafkaEventTypeResolver() {
    }

    public static JavaType resolve(String topic, byte[] data, Headers headers) {
        var eventTypeHeader = headers.lastHeader("event-type");
        if (eventTypeHeader != null) {
            String eventType = new String(eventTypeHeader.value(), StandardCharsets.UTF_8);
            if ("TradeExecuted".equals(eventType)) {
                return TYPES.constructType(TradeExecuted.class);
            }
            if ("NewsPublished".equals(eventType)) {
                return TYPES.constructType(NewsPublished.class);
            }
            if (!eventType.isBlank()) {
                return TYPES.constructType(Object.class);
            }
        }
        if (Topics.NEWS.equals(topic)) {
            return TYPES.constructType(NewsPublished.class);
        }
        if (Topics.TRADES.equals(topic)) {
            return TYPES.constructType(TradeExecuted.class);
        }
        return TYPES.constructType(Object.class);
    }
}
