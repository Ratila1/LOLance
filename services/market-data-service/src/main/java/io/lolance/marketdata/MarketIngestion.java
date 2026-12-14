package io.lolance.marketdata;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;

@Component
class MarketIngestion {
    private final EventDecoder decoder;
    private final ClickHouse store;
    private final KafkaTemplate<String, String> kafka;
    private final MeterRegistry metrics;
    private final LinkedHashMap<String, Boolean> recent = new LinkedHashMap<>(1024, 0.75f, true);
    private final Map<String, Long> sequences = new HashMap<>();
    record Revision(long trades, long hype, long players, long memes) {}
    private volatile Revision revision = new Revision(0, 0, 0, 0);

    MarketIngestion(EventDecoder decoder, ClickHouse store, KafkaTemplate<String, String> kafka,
                    MeterRegistry metrics) {
        this.decoder = decoder;
        this.store = store;
        this.kafka = kafka;
        this.metrics = metrics;
    }

    @Bean
    static DefaultErrorHandler marketRetry() {
        // Only infrastructure failures reach this handler. No offset may skip a failed insert.
        return new DefaultErrorHandler(new FixedBackOff(1000L, FixedBackOff.UNLIMITED_ATTEMPTS));
    }

    Revision revision() {
        return revision;
    }

    @KafkaListener(topics = {"trades", "hype", "players", "memes"}, concurrency = "1")
    void ingest(List<ConsumerRecord<String, String>> batch) throws Exception {
        var grouped = new LinkedHashMap<String, List<Map<String, Object>>>();
        var seen = new HashSet<String>();
        for (var record : batch) {
            EventDecoder.Row row;
            try {
                row = decoder.decode(record);
            } catch (RuntimeException badRecord) {
                reject(record);
                continue;
            }
            if (row == null) {
                continue;
            }
            String id = row.identity();
            if (id != null && (recent.get(id) != null || !seen.add(id))) {
                metrics.counter("market.data.dedup.skipped").increment();
                continue;
            }
            grouped.computeIfAbsent(row.table(), key -> new ArrayList<>()).add(row.values());
        }
        for (var group : grouped.entrySet()) {
            store.insert(group.getKey(), group.getValue());
        }
        revision = new Revision(revision.trades() + (grouped.containsKey("trades_raw") ? 1 : 0),
                revision.hype() + (grouped.containsKey("hype_raw") ? 1 : 0),
                revision.players() + (grouped.containsKey("players") ? 1 : 0),
                revision.memes() + (grouped.containsKey("instruments") ? 1 : 0));
        for (var trade : grouped.getOrDefault("trades_raw", List.of())) {
            String ticker = (String) trade.get("ticker");
            long sequence = (long) trade.get("sequence");
            if (sequence <= sequences.getOrDefault(ticker, -1L)) {
                metrics.counter("market.data.out.of.order").increment();
            } else {
                sequences.put(ticker, sequence);
            }
        }
        for (String id : seen) {
            recent.put(id, true);
            if (recent.size() > 100_000) {
                recent.pollFirstEntry();
            }
        }
        for (var record : batch) {
            metrics.counter("market.data.events.consumed", "topic", record.topic()).increment();
        }
    }

    private void reject(ConsumerRecord<String, String> record) throws Exception {
        var rejected = new ProducerRecord<String, String>(record.topic() + ".DLT", record.key(), record.value());
        record.headers().forEach(rejected.headers()::add);
        kafka.send(rejected).get(10, TimeUnit.SECONDS);
        metrics.counter("market.data.dlt", "topic", record.topic()).increment();
    }
}
