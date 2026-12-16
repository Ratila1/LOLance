package io.lolance.marketdata.storage;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class ClickHouse {
    private final WebClient client;
    private final String database;
    private final ObjectMapper json;
    private final MeterRegistry metrics;

    ClickHouse(WebClient.Builder builder, ObjectMapper json, MeterRegistry metrics,
               @Value("${market.clickhouse.url}") String url,
               @Value("${market.clickhouse.database}") String database,
               @Value("${market.clickhouse.username}") String user,
               @Value("${market.clickhouse.password}") String password) {
        if (!database.matches("[A-Za-z_][A-Za-z0-9_]{0,62}")) {
            throw new IllegalArgumentException("Invalid ClickHouse database name");
        }
        this.database = database;
        this.metrics = metrics;
        this.json = json;
        client = builder.baseUrl(url)
                .defaultHeader("X-ClickHouse-User", user)
                .defaultHeader("X-ClickHouse-Key", password)
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(32 * 1024 * 1024))
                .build();
    }

    /** Applies the bundled schema before ingestion starts. */
    @PostConstruct
    void initialize() throws IOException {
        execute("CREATE DATABASE IF NOT EXISTS " + database, "default").block();
        String schema = new ClassPathResource("clickhouse/schema.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        for (String ddl : schema.split(";")) {
            if (!ddl.isBlank()) {
                execute(ddl, database).block();
            }
        }
    }

    /** Runs SQL with bounded execution time and waits for ClickHouse to finish. */
    private Mono<String> execute(String sql, String db) {
        return client.post().uri("/?database={db}&wait_end_of_query=1&output_format_json_quote_64bit_integers=0"
                        + "&max_execution_time=10&max_threads=4", db)
                .contentType(MediaType.TEXT_PLAIN).bodyValue(sql)
                .retrieve().bodyToMono(String.class).defaultIfEmpty("").timeout(Duration.ofSeconds(15));
    }

    /** Writes one batch and records success metrics only after ClickHouse acknowledges it. */
    public void insert(String table, List<Map<String, Object>> rows) {
        String body = rows.stream().map(json::writeValueAsString).collect(Collectors.joining("\n"));
        metrics.timer("market.data.clickhouse.insert", "table", table)
                .record(() -> execute("INSERT INTO " + table + " FORMAT JSONEachRow\n" + body, database).block());
        metrics.summary("market.data.clickhouse.batch.size", "table", table).record(rows.size());
        metrics.counter("clickhouse.insert.rows", "table", table).increment(rows.size());
        metrics.counter("clickhouse.insert.batches", "table", table).increment();
    }

    /** Decodes ClickHouse's newline-separated JSON response away from the HTTP event loop. */
    public Mono<List<JsonNode>> query(String sql) {
        return execute(sql + " FORMAT JSONEachRow", database)
                .publishOn(Schedulers.boundedElastic())
                .map(body -> body.lines().filter(line -> !line.isBlank()).map(json::readTree).toList());
    }
}
