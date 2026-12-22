package io.lolance.exchange;

import io.lolance.exchange.domain.model.OutboxMessage;
import io.lolance.exchange.infrastructure.persistence.OutboxCleanupScheduler;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.Outbox.OUTBOX;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "exchange.security.admin-token=test-admin-token-test-token-1234567890",
                "exchange.security.internal-token=test-internal-token-test-token-123456789",
                "exchange.security.jwt.secret=test-secret-test-secret-test-secret-32",
                "exchange.security.jwt.issuer=test-issuer",
                "exchange.security.jwt.ttl-seconds=3600",
                "exchange.security.api-key-env=test",
                "exchange.mail.base-url=http://localhost:8081",
                "exchange.bootstrap.initial-balance-minor=1000000",
                "spring.mail.host=localhost",
                "spring.mail.port=1025",
                "exchange.outbox.retention-hours=1",
                "exchange.outbox.cleanup.interval-ms=3600000",
                "exchange.outbox.publisher.enabled=false"
        })
class OutboxCleanupTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16");

    @Autowired
    OutboxRepository outboxRepository;

    @Autowired
    OutboxCleanupScheduler cleanupScheduler;

    @Autowired
    MeterRegistry meterRegistry;

    @Autowired
    DSLContext dsl;

    @Test
    void cleanupDeletesOnlyOldTerminalRowsAndKeepsPendingBacklog() {
        Instant now = Instant.now();
        OutboxMessage oldPublished = OutboxMessage.pending(UUID.randomUUID(), "trades", "OLD-PUBLISHED",
                "TradeExecuted", "{\"eventType\":\"TradeExecuted\"}", null, now.minus(Duration.ofHours(2)));
        OutboxMessage oldPending = OutboxMessage.pending(UUID.randomUUID(), "trades", "OLD-PENDING",
                "TradeExecuted", "{\"eventType\":\"TradeExecuted\"}", null, now.minus(Duration.ofHours(2)));
        OutboxMessage fresh = OutboxMessage.pending(UUID.randomUUID(), "trades", "NEW",
                "TradeExecuted", "{\"eventType\":\"TradeExecuted\"}", null, now);
        outboxRepository.insert(oldPublished);
        outboxRepository.insert(oldPending);
        outboxRepository.insert(fresh);

        dsl.execute("update outbox set created_at = ?::timestamptz, available_at = ?::timestamptz where id in (?, ?)",
                OffsetDateTime.now().minus(Duration.ofHours(2)), OffsetDateTime.now().minus(Duration.ofHours(2)),
                oldPublished.id(), oldPending.id());
        dsl.execute("update outbox set published_at = ?::timestamptz where id = ?",
                OffsetDateTime.now().minus(Duration.ofHours(2)), oldPublished.id());

        cleanupScheduler.cleanupOutbox();

        assertThat(outboxExists(oldPublished.id())).isFalse();
        assertThat(outboxExists(oldPending.id())).as("unpublished backlog must survive cleanup").isTrue();
        assertThat(outboxExists(fresh.id())).isTrue();

        Counter counter = meterRegistry.find("exchange_outbox_cleaned_up_total").counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isGreaterThanOrEqualTo(1L);
    }

    private boolean outboxExists(UUID id) {
        return dsl.fetchCount(OUTBOX, OUTBOX.ID.eq(id)) > 0;
    }
}
