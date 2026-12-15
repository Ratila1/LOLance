package io.lolance.contracts.exchange;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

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
                "44444444-4444-4444-4444-444444444444",
                "TradeExecuted",
                1,
                "2026-12-09T10:10:00Z",
                "55555555-5555-5555-5555-555555555555",
                "STONKS",
                1L,
                120L,
                10L,
                "66666666-6666-6666-6666-666666666666",
                "77777777-7777-7777-7777-777777777777",
                "88888888-8888-8888-8888-888888888888",
                "99999999-9999-9999-9999-999999999999",
                TradeKind.NORMAL);
        String json = mapper.writeValueAsString(original);
        TradeExecuted back = mapper.readValue(json, TradeExecuted.class);
        assertEquals(original, back);
    }

    @Test
    void orderPlacedRoundTrip() throws Exception {
        OrderPlaced original = new OrderPlaced(
                "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaab",
                "OrderPlaced",
                1,
                "2026-12-09T10:09:00Z",
                "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
                "66666666-6666-6666-6666-666666666666",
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
                "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaab",
                "OrderCancelled",
                1,
                "2026-12-09T10:09:30Z",
                "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
                "66666666-6666-6666-6666-666666666666",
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
                "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaad",
                "OrderPartiallyFilled",
                1,
                "2026-12-09T10:09:10Z",
                "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbd",
                "66666666-6666-6666-6666-666666666666",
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
    void orderRejectedRoundTrip() throws Exception {
        OrderRejected original = new OrderRejected(
                "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaac",
                "OrderRejected",
                1,
                "2026-12-09T10:09:05Z",
                "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbc",
                "66666666-6666-6666-6666-666666666666",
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
                "cccccccc-cccc-cccc-cccc-cccccccccccc",
                "PlayerRegistered",
                1,
                "2026-12-09T10:01:00Z",
                "66666666-6666-6666-6666-666666666666",
                "Alice",
                PlayerKind.HUMAN,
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

        OrderCancelled cancelled = mapper.readValue(readFixture("order-cancelled.json"), OrderCancelled.class);
        assertEquals(OrderStatus.CANCELLED, cancelled.status());
        assertEquals("USER_CANCEL", cancelled.reason());

        OrderRejected rejected = mapper.readValue(readFixture("order-rejected.json"), OrderRejected.class);
        assertNull(rejected.priceMinor());
        assertEquals(OrderStatus.REJECTED, rejected.status());
        assertEquals("MARKET_NO_LIQUIDITY", rejected.reason());

        TradeExecuted trade = mapper.readValue(readFixture("trade-executed.json"), TradeExecuted.class);
        assertEquals(TradeKind.NORMAL, trade.kind());
        assertEquals(1L, trade.sequence());

        PlayerRegistered player = mapper.readValue(readFixture("player-registered.json"), PlayerRegistered.class);
        assertEquals(PlayerKind.HUMAN, player.kind());
        assertEquals(1000000L, player.initialBalanceMinor());
    }
}
