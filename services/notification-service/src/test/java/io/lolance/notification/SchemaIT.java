package io.lolance.notification;

import io.lolance.notification.support.PostgresContainerBase;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Result;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class SchemaIT extends PostgresContainerBase {

    @Autowired
    DSLContext dsl;

    @Test
    void createsAllTablesAndIndexes() {
        // Check tables exist
        Result<Record> tables = dsl.fetch("""
            SELECT table_name FROM information_schema.tables
            WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
            """);
        Set<String> tableNames = Set.of("telegram_links", "link_codes", "subscriptions",
                "sent_notifications", "notification_log", "last_prices", "last_market_prices",
                "daily_stats", "processed_trade_stats");
        assertThat(tables.map(r -> r.get("table_name", String.class)))
                .containsAll(tableNames);

        // Check indexes
        Result<Record> indexes = dsl.fetch("""
            SELECT indexname FROM pg_indexes WHERE schemaname = 'public'
            """);
        List<String> indexNames = indexes.map(r -> r.get("indexname", String.class));
        assertThat(indexNames).contains("idx_subscriptions_player_active");
        assertThat(indexNames).contains("idx_subscriptions_active_type_ticker");
        assertThat(indexNames).contains("uq_subscriptions_active_digest");
        assertThat(indexNames).contains("idx_link_codes_player_id");
        assertThat(indexNames).contains("idx_sent_notifications_stale_recovery");

        // Check V4 columns on sent_notifications
        Result<Record> sentCols = dsl.fetch("""
            SELECT column_name FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = 'sent_notifications'
            """);
        assertThat(sentCols.map(r -> r.get("column_name", String.class)))
                .contains("digest_day", "sent_at", "in_dlq");

        // Check V4/V5 ticker VARCHAR(16) on subscriptions, last_prices and last_market_prices
        Result<Record> tickerLengths = dsl.fetch("""
            SELECT table_name, character_maximum_length FROM information_schema.columns
            WHERE table_schema = 'public' AND column_name = 'ticker'
              AND table_name IN ('subscriptions', 'last_prices', 'last_market_prices')
            """);
        assertThat(tickerLengths.map(r -> r.get("character_maximum_length", Integer.class)))
                .containsOnly(16);

        // Check V5 last_triggered_at on subscriptions
        Result<Record> subCols = dsl.fetch("""
            SELECT column_name FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = 'subscriptions'
            """);
        assertThat(subCols.map(r -> r.get("column_name", String.class)))
                .contains("last_triggered_at");

        // Check sent_notifications PK
        Result<Record> pk = dsl.fetch("""
            SELECT column_name FROM information_schema.key_column_usage
            WHERE table_name = 'sent_notifications' AND constraint_name LIKE '%pkey%'
            """);
        assertThat(pk.map(r -> r.get("column_name", String.class))).containsExactly("notification_id");

        // Check notification_log PK
        Result<Record> nlogPk = dsl.fetch("""
            SELECT column_name FROM information_schema.key_column_usage
            WHERE table_name = 'notification_log' AND constraint_name LIKE '%pkey%'
            ORDER BY ordinal_position
            """);
        assertThat(nlogPk.map(r -> r.get("column_name", String.class))).containsExactly("subscription_id", "event_id");
    }
}