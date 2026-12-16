package io.lolance.crowdsimulator.catalog;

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
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;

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
                || !validPayload(record.value(), ticker)) {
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

    /** Checks that the payload is a JSON object and that any ticker in it agrees with the Kafka key. */
    private boolean validPayload(String value, String ticker) {
        if (value == null) {
            return false;
        }
        try {
            var payload = json.readTree(value);
            return payload.isObject() && (!payload.has("ticker") || ticker.equals(payload.path("ticker").asString()));
        } catch (JacksonException invalid) {
            return false;
        }
    }
}
