package io.lolance.contracts;

import io.lolance.contracts.events.OrderCancelled;
import io.lolance.contracts.events.OrderFilled;
import io.lolance.contracts.events.OrderPartiallyFilled;
import io.lolance.contracts.events.OrderPlaced;
import io.lolance.contracts.events.OrderRejected;
import io.lolance.contracts.events.OrderSide;
import io.lolance.contracts.events.OrderStatus;
import io.lolance.contracts.events.OrderType;
import io.lolance.contracts.events.PlayerRegistered;
import io.lolance.contracts.events.TradeExecuted;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class EventContractRoundTripTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static Path fixture(String name) throws NoSuchFileException {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("fixtures").resolve("events").resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new NoSuchFileException(name);
    }

    @Test
    void tradeExecutedRoundTrip() throws Exception {
        TradeExecuted original = new TradeExecuted(
                UUID.fromString("44444444-4444-4444-4444-444444444444"),
                Instant.parse("2026-12-09T10:10:00Z"),
                1,
                UUID.fromString("55555555-5555-5555-5555-555555555555"),
                1L,
                "STONKS",
                120L,
                10L,
                UUID.fromString("66666666-6666-6666-6666-666666666666"),
                UUID.fromString("77777777-7777-7777-7777-777777777777"),
                UUID.fromString("88888888-8888-8888-8888-888888888888"),
                UUID.fromString("99999999-9999-9999-9999-999999999999"),
                TradeExecuted.TradeKind.MATCH);
        String json = mapper.writeValueAsString(original);
        TradeExecuted back = mapper.readValue(json, TradeExecuted.class);
        assertEquals(original, back);
    }

    @Test
    void orderPlacedRoundTrip() throws Exception {
        OrderPlaced original = new OrderPlaced(
                UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaab"),
                Instant.parse("2026-12-09T10:09:00Z"),
                1,
                UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"),
                UUID.fromString("66666666-6666-6666-6666-666666666666"),
                "STONKS",
                OrderSide.BUY,
                OrderType.LIMIT,
                10L,
                120L,
                0L,
                OrderStatus.OPEN,
                "ACCEPTED");
        String json = mapper.writeValueAsString(original);
        OrderPlaced back = mapper.readValue(json, OrderPlaced.class);
        assertEquals(original, back);
    }

    @Test
    void orderCancelledRoundTrip() throws Exception {
        OrderCancelled original = new OrderCancelled(
                UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaab"),
                Instant.parse("2026-12-09T10:09:30Z"),
                1,
                UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"),
                UUID.fromString("66666666-6666-6666-6666-666666666666"),
                "STONKS",
                OrderSide.BUY,
                OrderType.LIMIT,
                10L,
                120L,
                0L,
                OrderStatus.CANCELLED,
                "USER_CANCEL");
        String json = mapper.writeValueAsString(original);
        OrderCancelled back = mapper.readValue(json, OrderCancelled.class);
        assertEquals(original, back);
    }

    @Test
    void orderPartiallyFilledRoundTrip() throws Exception {
        OrderPartiallyFilled original = new OrderPartiallyFilled(
                UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaad"),
                Instant.parse("2026-12-09T10:09:10Z"),
                1,
                UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbd"),
                UUID.fromString("66666666-6666-6666-6666-666666666666"),
                "STONKS",
                OrderSide.BUY,
                OrderType.LIMIT,
                10L,
                120L,
                4L,
                OrderStatus.PARTIALLY_FILLED,
                null);
        String json = mapper.writeValueAsString(original);
        OrderPartiallyFilled back = mapper.readValue(json, OrderPartiallyFilled.class);
        assertEquals(original, back);
    }

    @Test
    void orderFilledRoundTrip() throws Exception {
        OrderFilled original = new OrderFilled(
                UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaae"),
                Instant.parse("2026-12-09T10:09:20Z"),
                1,
                UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbe"),
                UUID.fromString("66666666-6666-6666-6666-666666666666"),
                "STONKS",
                OrderSide.BUY,
                OrderType.LIMIT,
                10L,
                120L,
                10L,
                OrderStatus.FILLED,
                null);
        String json = mapper.writeValueAsString(original);
        OrderFilled back = mapper.readValue(json, OrderFilled.class);
        assertEquals(original, back);
    }

    @Test
    void orderRejectedRoundTrip() throws Exception {
        OrderRejected original = new OrderRejected(
                UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaac"),
                Instant.parse("2026-12-09T10:09:05Z"),
                1,
                UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbc"),
                UUID.fromString("66666666-6666-6666-6666-666666666666"),
                "STONKS",
                OrderSide.BUY,
                OrderType.MARKET,
                10L,
                null,
                0L,
                OrderStatus.REJECTED,
                "MARKET_NO_LIQUIDITY");
        String json = mapper.writeValueAsString(original);
        OrderRejected back = mapper.readValue(json, OrderRejected.class);
        assertEquals(original, back);
    }

    @Test
    void playerRegisteredRoundTrip() throws Exception {
        PlayerRegistered original = new PlayerRegistered(
                UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc"),
                Instant.parse("2026-12-09T10:01:00Z"),
                1,
                UUID.fromString("66666666-6666-6666-6666-666666666666"),
                "Alice",
                PlayerRegistered.PlayerKind.HUMAN,
                1000000L);
        String json = mapper.writeValueAsString(original);
        PlayerRegistered back = mapper.readValue(json, PlayerRegistered.class);
        assertEquals(original, back);
    }

    private static String readFixture(String name) throws java.io.IOException {
        String text = Files.readString(fixture(name));
        if (!text.isEmpty() && text.charAt(0) == 65279) {
            text = text.substring(1);
        }
        return text;
    }

    @Test
    void fixturesDeserializeToRecords() throws Exception {
        OrderPlaced placed = mapper.readValue(readFixture("order-placed.json"), OrderPlaced.class);
        assertEquals("OrderPlaced", placed.eventType());
        assertEquals(OrderStatus.OPEN, placed.status());
        assertEquals(Long.valueOf(120L), placed.priceMinor());
        assertEquals("ACCEPTED", placed.reason());

        OrderPartiallyFilled partially = mapper.readValue(readFixture("order-partially-filled.json"), OrderPartiallyFilled.class);
        assertEquals(OrderStatus.PARTIALLY_FILLED, partially.status());
        assertEquals(4L, partially.filledQuantity());
        assertNull(partially.reason());

        OrderFilled filled = mapper.readValue(readFixture("order-filled.json"), OrderFilled.class);
        assertEquals(OrderStatus.FILLED, filled.status());
        assertEquals(10L, filled.filledQuantity());

        OrderCancelled cancelled = mapper.readValue(readFixture("order-cancelled.json"), OrderCancelled.class);
        assertEquals(OrderStatus.CANCELLED, cancelled.status());
        assertEquals("USER_CANCEL", cancelled.reason());

        OrderRejected rejected = mapper.readValue(readFixture("order-rejected.json"), OrderRejected.class);
        assertNull(rejected.priceMinor());
        assertEquals(OrderStatus.REJECTED, rejected.status());
        assertEquals("MARKET_NO_LIQUIDITY", rejected.reason());

        TradeExecuted trade = mapper.readValue(readFixture("trade-executed.json"), TradeExecuted.class);
        assertEquals(TradeExecuted.TradeKind.MATCH, trade.kind());
        assertEquals(1L, trade.sequence());

        PlayerRegistered player = mapper.readValue(readFixture("player-registered.json"), PlayerRegistered.class);
        assertEquals(PlayerRegistered.PlayerKind.HUMAN, player.kind());
        assertEquals(1000000L, player.initialBalanceMinor());
    }
}
