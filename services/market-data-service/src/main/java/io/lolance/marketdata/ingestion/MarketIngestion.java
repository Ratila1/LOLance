package io.lolance.marketdata.ingestion;

import io.lolance.marketdata.storage.ClickHouse;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
public class MarketIngestion {
    private final EventDecoder decoder;
    private final ClickHouse store;
    private final KafkaTemplate<String, String> kafka;
    private final MeterRegistry metrics;
    private final LinkedHashMap<String, Boolean> recentEventIds = new LinkedHashMap<>(1024, 0.75f, true);
    private final Map<String, Long> lastSequenceByTicker = new HashMap<>();
    public record Revision(long trades, long hype, long players, long memes) {}
    private volatile Revision revision = new Revision(0, 0, 0, 0);

    MarketIngestion(EventDecoder decoder, ClickHouse store, KafkaTemplate<String, String> kafka,
                    MeterRegistry metrics) {
        this.decoder = decoder;
        this.store = store;
        this.kafka = kafka;
        this.metrics = metrics;
    }

    /** Retries failed Kafka batches so a storage error cannot skip their offsets. */
    @Bean
    static DefaultErrorHandler marketRetry() {
        // Only infrastructure failures reach this handler. No offset may skip a failed insert.
        return new DefaultErrorHandler(new FixedBackOff(1000L, FixedBackOff.UNLIMITED_ATTEMPTS));
    }

    /** Returns the counters used to detect changes since the last snapshot. */
    public Revision revision() {
        return revision;
    }

    /** Replays retained listings independently of offsets for trades, reactions and registrations. */
    @KafkaListener(topics = "memes", groupId = "${spring.kafka.consumer.group-id}-catalog-v2",
            properties = "auto.offset.reset=earliest", concurrency = "1")
    void ingestCatalog(List<ConsumerRecord<String, String>> batch) throws Exception {
        ingest(batch);
    }

    /** Serializes storage and revision updates from the two Kafka listeners. */
    @KafkaListener(topics = {"trades", "hype", "players"}, concurrency = "1")
    synchronized void ingest(List<ConsumerRecord<String, String>> batch) throws Exception {
        var rowsByTable = new LinkedHashMap<String, List<Map<String, Object>>>();
        var batchEventIds = new HashSet<String>();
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
            if (id != null && (recentEventIds.get(id) != null || !batchEventIds.add(id))) {
                metrics.counter("market.data.dedup.skipped").increment();
                continue;
            }
            rowsByTable.computeIfAbsent(row.table(), key -> new ArrayList<>()).add(row.values());
        }
        for (var group : rowsByTable.entrySet()) {
            store.insert(group.getKey(), group.getValue());
        }
        revision = new Revision(revision.trades() + (rowsByTable.containsKey("trades_raw") ? 1 : 0),
                revision.hype() + (rowsByTable.containsKey("hype_raw") ? 1 : 0),
                revision.players() + (rowsByTable.containsKey("players") ? 1 : 0),
                revision.memes() + (rowsByTable.containsKey("instruments") ? 1 : 0));
        recordTradeSequences(rowsByTable.getOrDefault("trades_raw", List.of()));
        rememberStoredEvents(batchEventIds);
        for (var record : batch) {
            metrics.counter("market.data.events.consumed", "topic", record.topic()).increment();
        }
    }

    /** Counts out-of-order trades without dropping them from storage. */
    private void recordTradeSequences(List<Map<String, Object>> trades) {
        for (var trade : trades) {
            String ticker = (String) trade.get("ticker");
            long sequence = (long) trade.get("sequence");
            if (sequence <= lastSequenceByTicker.getOrDefault(ticker, -1L)) {
                metrics.counter("market.data.out.of.order").increment();
            } else {
                lastSequenceByTicker.put(ticker, sequence);
            }
        }
    }

    /** Remembers stored event IDs in a bounded cache to skip recent duplicate deliveries. */
    private void rememberStoredEvents(Set<String> batchEventIds) {
        for (String id : batchEventIds) {
            recentEventIds.put(id, true);
            if (recentEventIds.size() > 100_000) {
                recentEventIds.pollFirstEntry();
            }
        }
    }

    /** Waits for the dead-letter write before letting the listener continue. */
    private void reject(ConsumerRecord<String, String> record) throws Exception {
        var rejected = new ProducerRecord<String, String>(record.topic() + ".DLT", record.key(), record.value());
        record.headers().forEach(rejected.headers()::add);
        kafka.send(rejected).get(10, TimeUnit.SECONDS);
        metrics.counter("market.data.dlt", "topic", record.topic()).increment();
    }
}
