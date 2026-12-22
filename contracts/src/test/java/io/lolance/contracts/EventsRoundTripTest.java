package io.lolance.contracts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.lolance.contracts.events.HypeEvent;
import io.lolance.contracts.events.MemeDelisted;
import io.lolance.contracts.events.MemeListed;
import io.lolance.contracts.events.NewsPublished;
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

import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EventsRoundTripTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .findAndRegisterModules();

    @Test
    void tradeExecutedRoundTrip() throws Exception {
        var original = new TradeExecuted(
                UUID.fromString("0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e01"),
                Instant.parse("2026-12-09T10:15:30.123Z"),
                1,
                UUID.fromString("0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e02"),
                4812L,
                "STONKS",
                1250L,
                40L,
                UUID.fromString("0192f4a0-0000-7000-8000-00000000b0b1"),
                UUID.fromString("0192f4a0-0000-7000-8000-0000000000aa"),
                UUID.fromString("0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e03"),
                UUID.fromString("0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e04"),
                TradeExecuted.TradeKind.MATCH
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, TradeExecuted.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void tradeExecutedFromFixture() throws Exception {
        try (InputStream is = getClass().getResourceAsStream("/events/trade-executed.json")) {
            var event = mapper.readValue(is, TradeExecuted.class);

            assertThat(event.ticker()).isEqualTo("STONKS");
            assertThat(event.priceMinor()).isEqualTo(120L);
            assertThat(event.kind()).isEqualTo(TradeExecuted.TradeKind.MATCH);
        }
    }

    @Test
    void newsPublishedRoundTrip() throws Exception {
        var original = new NewsPublished(
                UUID.fromString("0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e10"),
                Instant.parse("2026-12-09T10:20:00.000Z"),
                1,
                UUID.fromString("0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e11"),
                UUID.fromString("0192f4a1-0000-7000-8000-0000000000e1"),
                "STONKS",
                NewsPublished.NewsType.TRENDING,
                "STONKS hits new all-time high!",
                Instant.parse("2026-12-09T10:20:00.000Z")
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, NewsPublished.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void newsPublishedFromFixture() throws Exception {
        try (InputStream is = getClass().getResourceAsStream("/events/news-published.json")) {
            var event = mapper.readValue(is, NewsPublished.class);

            assertThat(event.ticker()).isEqualTo("STONKS");
            assertThat(event.newsType()).isEqualTo(NewsPublished.NewsType.TRENDING);
        }
    }

    @Test
    void memeListedFromFixture() throws Exception {
        try (InputStream is = getClass().getResourceAsStream("/events/meme-listed.json")) {
            var event = mapper.readValue(is, MemeListed.class);

            assertThat(event.ticker()).isEqualTo("STONKS");
            assertThat(event.totalShares()).isEqualTo(10000L);
        }
    }

    @Test
    void memeDelistedRoundTrip() throws Exception {
        var original = new MemeDelisted(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                "STONKS",
                MemeDelisted.DelistReason.BANNED,
                UUID.randomUUID()
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, MemeDelisted.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void hypeEventRoundTrip() throws Exception {
        var original = new HypeEvent(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                "STONKS",
                HypeEvent.ReactionType.LIKE,
                100L,
                "crowd-simulator"
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, HypeEvent.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void orderPlacedRoundTrip() throws Exception {
        var original = new OrderPlaced(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "STONKS",
                OrderSide.BUY,
                OrderType.LIMIT,
                100L,
                1500L,
                0L,
                OrderStatus.OPEN,
                "ACCEPTED"
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, OrderPlaced.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void orderPartiallyFilledRoundTrip() throws Exception {
        var original = new OrderPartiallyFilled(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "STONKS",
                OrderSide.BUY,
                OrderType.LIMIT,
                10L,
                120L,
                4L,
                OrderStatus.PARTIALLY_FILLED,
                null
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, OrderPartiallyFilled.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void orderFilledRoundTrip() throws Exception {
        var original = new OrderFilled(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "STONKS",
                OrderSide.SELL,
                OrderType.LIMIT,
                10L,
                120L,
                10L,
                OrderStatus.FILLED,
                null
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, OrderFilled.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void orderCancelledRoundTrip() throws Exception {
        var original = new OrderCancelled(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "STONKS",
                OrderSide.BUY,
                OrderType.LIMIT,
                10L,
                120L,
                0L,
                OrderStatus.CANCELLED,
                "USER_CANCEL"
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, OrderCancelled.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void orderRejectedRoundTrip() throws Exception {
        var original = new OrderRejected(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "STONKS",
                OrderSide.BUY,
                OrderType.MARKET,
                10L,
                null,
                0L,
                OrderStatus.REJECTED,
                "MARKET_NO_LIQUIDITY"
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, OrderRejected.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void playerRegisteredRoundTrip() throws Exception {
        var original = new PlayerRegistered(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                "TestPlayer",
                PlayerRegistered.PlayerKind.HUMAN,
                1_000_000L
        );

        String json = mapper.writeValueAsString(original);
        var deserialized = mapper.readValue(json, PlayerRegistered.class);

        assertThat(deserialized).isEqualTo(original);
    }

    @Test
    void factoryMethodsSetEnvelope() {
        var listed = MemeListed.of(UUID.randomUUID(), "STONKS", "Stonks", "https://img.example/stonks.png", List.of("meme"), 1000L);
        assertThat(listed.schemaVersion()).isEqualTo(1);
        assertThat(listed.eventId()).isNotNull();
        assertThat(listed.occurredAt()).isNotNull();
        assertThat(listed.totalShares()).isEqualTo(MemeListed.DEFAULT_TOTAL_SHARES);
    }

    @Test
    void unknownFieldsAreIgnored() throws Exception {
        String jsonWithExtra = """
            {
              "eventId": "0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e01",
              "eventType": "TradeExecuted",
              "occurredAt": "2026-12-09T10:15:30.123Z",
              "schemaVersion": 1,
              "tradeId": "0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e02",
              "sequence": 4812,
              "ticker": "STONKS",
              "priceMinor": 1250,
              "quantity": 40,
              "buyerId": "0192f4a0-0000-7000-8000-00000000b0b1",
              "sellerId": "0192f4a0-0000-7000-8000-0000000000aa",
              "buyOrderId": "0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e03",
              "sellOrderId": "0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e04",
              "aggressorSide": "BUY",
              "kind": "MATCH",
              "unknownField": "should be ignored"
            }
            """;

        var event = mapper.readValue(jsonWithExtra, TradeExecuted.class);
        assertThat(event.ticker()).isEqualTo("STONKS");
    }

    @Test
    void enumValuesAreUpperSnakeCase() throws Exception {
        var order = new OrderCancelled(
                UUID.randomUUID(),
                Instant.now(),
                1,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "TEST",
                OrderSide.BUY,
                OrderType.LIMIT,
                10L,
                100L,
                0L,
                OrderStatus.CANCELLED,
                "USER_CANCEL"
        );

        String json = mapper.writeValueAsString(order);
        assertThat(json).contains("\"side\":\"BUY\"");
        assertThat(json).contains("\"status\":\"CANCELLED\"");
    }
}
