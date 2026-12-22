package io.lolance.marketdata.ingestion;

import io.lolance.contracts.Topics;
import io.lolance.contracts.events.HypeEvent;
import io.lolance.contracts.events.MemeDelisted;
import io.lolance.contracts.events.MemeListed;
import io.lolance.contracts.events.PlayerRegistered;
import io.lolance.contracts.events.TradeExecuted;
import io.lolance.marketdata.TickerFormat;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
class EventDecoder {
    private static final Map<String, String> TOPICS = Map.of(
            "TradeExecuted", Topics.TRADES,
            "HypeEvent", Topics.HYPE,
            "PlayerRegistered", Topics.PLAYERS,
            "MemeListed", Topics.MEMES,
            "MemeDelisted", Topics.MEMES);

    record Row(String table, String identity, Map<String, Object> values) {}

    private final ObjectMapper json;

    EventDecoder(ObjectMapper json) {
        this.json = json;
    }

    /**
     * Validates the Kafka envelope and maps supported contract events to ClickHouse rows.
     * Returns null for an unsupported event type.
     */
    Row decode(ConsumerRecord<String, String> record) {
        var header = record.headers().lastHeader("event-type");
        String type = header == null || header.value() == null ? "" : new String(header.value(), UTF_8);
        if (!type.isBlank() && !TOPICS.containsKey(type)) {
            return null;
        }
        JsonNode node = json.readTree(record.value());
        if (type.isBlank()) {
            type = text(node, "eventType", 100);
        }
        if (!TOPICS.containsKey(type)) {
            return null;
        }
        if (!record.topic().equals(TOPICS.get(type))
                || (node.has("schemaVersion") && number(node, "schemaVersion", 1) != 1)) {
            throw new IllegalArgumentException("Invalid topic or schema version");
        }
        return switch (type) {
            case "TradeExecuted" -> decodeTrade(record, node);
            case "HypeEvent" -> decodeHype(record, node);
            case "PlayerRegistered" -> decodePlayer(record, node);
            case "MemeListed" -> decodeListed(record, node);
            case "MemeDelisted" -> decodeDelisted(record, node);
            default -> throw new IllegalArgumentException("Unsupported event");
        };
    }

    /** Verifies that the player ID matches the Kafka key before recording the starting balance. */
    private Row decodePlayer(ConsumerRecord<String, String> record, JsonNode node) {
        PlayerRegistered event = json.treeToValue(node, PlayerRegistered.class);
        UUID id = requireNonNull(event.playerId(), "playerId");
        if (!id.toString().equalsIgnoreCase(record.key())) {
            throw new IllegalArgumentException("Invalid player key");
        }
        String displayName = text(node, "displayName", 200);
        if (event.kind() == null || event.initialBalanceMinor() < 0) {
            throw new IllegalArgumentException("Invalid player event");
        }
        return new Row("players", null, Map.of(
                "playerId", id,
                "displayName", displayName,
                "kind", event.kind().name(),
                "initialBalanceMinor", event.initialBalanceMinor(),
                "revision", record.offset()));
    }

    /** Checks that the trade value fits in a long before storing the price and quantity. */
    private Row decodeTrade(ConsumerRecord<String, String> record, JsonNode node) {
        TradeExecuted event = json.treeToValue(node, TradeExecuted.class);
        String ticker = ticker(record, event.ticker());
        long price = event.priceMinor();
        long quantity = event.quantity();
        if (price < 1 || quantity < 1) {
            throw new IllegalArgumentException("Invalid trade amount");
        }
        Math.multiplyExact(price, quantity);
        long time = time(event.occurredAt());
        UUID tradeId = requireNonNull(event.tradeId(), "tradeId");
        UUID buyerId = requireNonNull(event.buyerId(), "buyerId");
        UUID sellerId = requireNonNull(event.sellerId(), "sellerId");
        if (event.sequence() < 0 || event.kind() == null) {
            throw new IllegalArgumentException("Invalid trade event");
        }
        return new Row("trades_raw", ticker + "/" + tradeId, Map.of(
                "tradeId", tradeId,
                "ticker", ticker,
                "sequence", event.sequence(),
                "priceMinor", price,
                "quantity", quantity,
                "buyerId", buyerId,
                "sellerId", sellerId,
                "timeMs", time,
                "kind", event.kind().name()));
    }

    /** Stores the reaction count and its source for hype aggregation. */
    private Row decodeHype(ConsumerRecord<String, String> record, JsonNode node) {
        HypeEvent event = json.treeToValue(node, HypeEvent.class);
        String ticker = ticker(record, event.ticker());
        UUID eventId = requireNonNull(event.eventId(), "eventId");
        String source = text(node, "source", 128);
        if (event.count() < 1 || event.reactionType() == null) {
            throw new IllegalArgumentException("Invalid hype event");
        }
        return new Row("hype_raw", eventId.toString(), Map.of(
                "eventId", eventId,
                "ticker", ticker,
                "timeMs", time(event.occurredAt()),
                "count", event.count(),
                "source", source,
                "reactionType", event.reactionType().name()));
    }

    /** Records the listing state and retains the Kafka offset as its storage revision. */
    private Row decodeListed(ConsumerRecord<String, String> record, JsonNode node) {
        MemeListed event = json.treeToValue(node, MemeListed.class);
        String ticker = ticker(record, event.ticker());
        if (event.initialPriceMinor() < 1) {
            throw new IllegalArgumentException("Invalid listing price");
        }
        return new Row("instruments", null, Map.of(
                "ticker", ticker,
                "active", 1,
                "initialPriceMinor", event.initialPriceMinor(),
                "timeMs", time(event.occurredAt()),
                "revision", record.offset()));
    }

    /** Marks the instrument as no longer tradable. */
    private Row decodeDelisted(ConsumerRecord<String, String> record, JsonNode node) {
        MemeDelisted event = json.treeToValue(node, MemeDelisted.class);
        String ticker = ticker(record, event.ticker());
        if (event.reason() == null) {
            throw new IllegalArgumentException("Invalid delisting reason");
        }
        return new Row("instruments", null, Map.of(
                "ticker", ticker,
                "active", 0,
                "initialPriceMinor", 0,
                "timeMs", time(event.occurredAt()),
                "revision", record.offset()));
    }

    private static String ticker(ConsumerRecord<String, String> record, String ticker) {
        if (ticker == null || !TickerFormat.isValid(ticker) || !ticker.equals(record.key())) {
            throw new IllegalArgumentException("Invalid ticker key");
        }
        return ticker;
    }

    private static long time(java.time.Instant occurredAt) {
        if (occurredAt == null) {
            throw new IllegalArgumentException("Invalid event time");
        }
        long time = occurredAt.toEpochMilli();
        if (time < 0) {
            throw new IllegalArgumentException("Invalid event time");
        }
        return time;
    }

    private static <T> T requireNonNull(T value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field);
        }
        return value;
    }

    private static String text(JsonNode node, String field, int maxLength) {
        var value = node.path(field);
        if (!value.isString() || value.asString().isBlank() || value.asString().length() > maxLength) {
            throw new IllegalArgumentException(field);
        }
        return value.asString();
    }

    private static long number(JsonNode node, String field, long min) {
        var value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < min) {
            throw new IllegalArgumentException(field);
        }
        return value.asLong();
    }
}
