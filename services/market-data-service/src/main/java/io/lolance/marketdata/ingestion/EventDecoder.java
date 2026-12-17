package io.lolance.marketdata.ingestion;

import io.lolance.marketdata.TickerFormat;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
class EventDecoder {
    private static final Map<String, String> TOPICS = Map.of(
            "TradeExecuted", "trades", "HypeEvent", "hype", "PlayerRegistered", "players",
            "MemeListed", "memes", "MemeDelisted", "memes");

    record Row(String table, String identity, Map<String, Object> values) {}

    private final ObjectMapper json;

    EventDecoder(ObjectMapper json) {
        this.json = json;
    }

    /**
     * Validates the Kafka envelope and maps supported events to ClickHouse rows. Returns null for an
     * unsupported event type.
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
        if (type.equals("PlayerRegistered")) {
            return decodePlayer(record, node);
        }

        String ticker = text(node, "ticker", TickerFormat.MAX_LENGTH);
        if (!TickerFormat.isValid(ticker) || !ticker.equals(record.key())) {
            throw new IllegalArgumentException("Invalid ticker key");
        }
        String timestamp = type.equals("TradeExecuted") && node.has("executedAt") ? "executedAt" : "occurredAt";
        long time = Instant.parse(text(node, timestamp, 64)).toEpochMilli();
        if (time < 0) {
            throw new IllegalArgumentException("Invalid event time");
        }
        return switch (type) {
            case "TradeExecuted" -> decodeTrade(node, ticker, time);
            case "HypeEvent" -> decodeHype(node, ticker, time);
            case "MemeListed", "MemeDelisted" -> decodeInstrument(node, ticker, type, time, record.offset());
            default -> throw new IllegalArgumentException("Unsupported event");
        };
    }

    /**
     * Uses the Kafka key to verify the player ID before recording the starting balance for the
     * leaderboard.
     */
    private Row decodePlayer(ConsumerRecord<String, String> record, JsonNode node) {
        UUID id = uuid(node, "playerId");
        if (!id.toString().equalsIgnoreCase(record.key())) {
            throw new IllegalArgumentException("Invalid player key");
        }
        return new Row("players", null, Map.of("playerId", id, "displayName", text(node, "displayName", 200),
                "kind", choice(node, "kind", Set.of("HUMAN", "BOT", "MARKET_MAKER", "SYSTEM")),
                "initialBalanceMinor", number(node, "initialBalanceMinor", 0), "revision", record.offset()));
    }

    /** Checks that the trade value fits in a long before storing the price and quantity. */
    private Row decodeTrade(JsonNode node, String ticker, long time) {
        UUID tradeId = uuid(node, "tradeId");
        long price = number(node, "priceMinor", 1);
        long quantity = number(node, "quantity", 1);
        Math.multiplyExact(price, quantity);
        return new Row("trades_raw", ticker + "/" + tradeId, Map.of(
                "tradeId", tradeId, "ticker", ticker, "sequence", number(node, "sequence", 0),
                "priceMinor", price, "quantity", quantity, "buyerId", uuid(node, "buyerId"),
                "sellerId", uuid(node, "sellerId"), "timeMs", time,
                "kind", choice(node, "kind", Set.of("MATCH", "DELISTING_SETTLEMENT"))));
    }

    /** Stores the reaction count and its source for hype aggregation. */
    private Row decodeHype(JsonNode node, String ticker, long time) {
        UUID id = uuid(node, "eventId");
        return new Row("hype_raw", id.toString(), Map.of(
                "eventId", id, "ticker", ticker, "timeMs", time, "count", number(node, "count", 1),
                "source", text(node, "source", 128),
                "reactionType", choice(node, "reactionType", Set.of("VIEW", "LIKE", "REPOST"))));
    }

    /** Records the listing state and retains the Kafka offset as its storage revision. */
    private Row decodeInstrument(JsonNode node, String ticker, String type, long time, long offset) {
        boolean listed = type.equals("MemeListed");
        return new Row("instruments", null, Map.of("ticker", ticker, "active", listed ? 1 : 0,
                "initialPriceMinor", listed ? number(node, "initialPriceMinor", 1) : 0,
                "timeMs", time, "revision", offset));
    }

    private static UUID uuid(JsonNode node, String field) {
        String value = text(node, field, 36);
        UUID id = UUID.fromString(value);
        if (!id.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException(field);
        }
        return id;
    }

    private static String text(JsonNode node, String field, int maxLength) {
        var value = node.path(field);
        if (!value.isString() || value.asString().isBlank() || value.asString().length() > maxLength) {
            throw new IllegalArgumentException(field);
        }
        return value.asString();
    }

    private static String choice(JsonNode node, String field, Set<String> allowed) {
        String value = text(node, field, 40);
        if (!allowed.contains(value)) {
            throw new IllegalArgumentException(field);
        }
        return value;
    }

    private static long number(JsonNode node, String field, long min) {
        var value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < min) {
            throw new IllegalArgumentException(field);
        }
        return value.asLong();
    }
}
