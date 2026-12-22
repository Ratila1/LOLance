package io.lolance.crowdsimulator.catalog;

import io.lolance.contracts.events.MemeDelisted;
import io.lolance.contracts.events.MemeListed;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.event.ListenerContainerIdleEvent;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
public class MemeLifecycleListener {
    private static final Pattern TICKER = Pattern.compile("[A-Z0-9][A-Z0-9-]{1,15}");
    private final MemeRegistry registry;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;

    MemeLifecycleListener(MemeRegistry registry, KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.registry = registry;
        this.kafka = kafka;
        this.json = json;
    }

    /** Applies a Kafka batch before checking whether the catalog has finished replaying. */
    @KafkaListener(topics = "memes", containerFactory = "lifecycleFactory")
    public void onEvents(ConsumerRecords<String, String> records, Consumer<?, ?> consumer) throws Exception {
        for (var record : records) {
            onMemeEvent(record);
        }
        registry.checkReplay(consumer);
    }

    /** Checks replay progress when Kafka has no visible records left to deliver. */
    @EventListener
    void onIdle(ListenerContainerIdleEvent idle) {
        // Compaction can leave gaps after the last visible record.
        registry.checkReplay(idle.getConsumer());
    }

    /** Applies listing events and sends malformed records to the dead-letter topic before returning. */
    void onMemeEvent(ConsumerRecord<String, String> record) throws Exception {
        String ticker = record.key();
        var header = record.headers().lastHeader("event-type");
        String type = header == null || header.value() == null ? "" : new String(header.value(), UTF_8);
        if (!type.isBlank() && !type.equals("MemeListed") && !type.equals("MemeDelisted")) {
            return;
        }
        if (type.isBlank() || ticker == null || !TICKER.matcher(ticker).matches()
                || !validPayload(record.value(), ticker, type)) {
            var rejected = new ProducerRecord<String, String>("memes.DLT", ticker, record.value());
            record.headers().forEach(rejected.headers()::add);
            kafka.send(rejected).get(10, TimeUnit.SECONDS);
            return;
        }
        switch (type) {
            case "MemeListed" -> registry.list(ticker);
            case "MemeDelisted" -> registry.delist(ticker);
        }
    }

    /** Validates the payload against the shared contract and checks that its ticker agrees with the Kafka key. */
    private boolean validPayload(String value, String ticker, String type) {
        if (value == null) {
            return false;
        }
        try {
            JsonNode payload = json.readTree(value);
            if (!payload.isObject()) {
                return false;
            }
            if (type.equals("MemeListed")) {
                MemeListed event = json.treeToValue(payload, MemeListed.class);
                return ticker.equals(event.ticker()) && event.eventId() != null && event.memeId() != null
                        && event.occurredAt() != null && event.title() != null && event.initialPriceMinor() >= 1;
            }
            MemeDelisted event = json.treeToValue(payload, MemeDelisted.class);
            return ticker.equals(event.ticker()) && event.eventId() != null && event.memeId() != null
                    && event.occurredAt() != null && event.reason() != null;
        } catch (RuntimeException invalid) {
            return false;
        }
    }
}
