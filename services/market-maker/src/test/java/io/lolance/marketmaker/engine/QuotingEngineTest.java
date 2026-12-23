package io.lolance.marketmaker.engine;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.lolance.marketmaker.config.MarketMakerProperties;
import io.lolance.marketmaker.exchange.ExchangeClient;
import io.lolance.marketmaker.http.HttpClientConfig;
import io.lolance.marketmaker.http.HttpTransport;
import io.lolance.marketmaker.http.RequestPacer;
import io.lolance.marketmaker.marketdata.MarketDataClient;
import io.lolance.marketmaker.metrics.MarketMakerMetrics;
import io.lolance.marketmaker.strategy.QuotingStrategy;
import io.lolance.marketmaker.time.FakeTimeSource;
import io.lolance.marketmaker.time.TimeSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

class QuotingEngineTest {

    private static final String TRADING_INSTRUMENTS = """
            [
              {
                "ticker": "STONKS",
                "memeId": "22222222-2222-2222-2222-222222222222",
                "status": "TRADING",
                "lastPriceMinor": 120,
                "initialPriceMinor": 120,
                "totalShares": 10000,
                "listedAt": "2026-12-09T10:00:00Z"
              }
            ]
            """;

    private static final String DELISTED_INSTRUMENTS = """
            [
              {
                "ticker": "STONKS",
                "memeId": "22222222-2222-2222-2222-222222222222",
                "status": "DELISTED",
                "lastPriceMinor": 120,
                "initialPriceMinor": 120,
                "totalShares": 10000,
                "listedAt": "2026-12-09T10:00:00Z"
              }
            ]
            """;

    /** The same instrument, but the market has moved far away from the listing price. */
    private static final String CHEAP_MARKET_ORDERBOOK = """
            {
              "ticker": "STONKS",
              "lastPriceMinor": 60,
              "bids": [{"priceMinor": 59, "quantity": 5}],
              "asks": [{"priceMinor": 61, "quantity": 7}],
              "asOf": "2026-12-09T10:10:00Z"
            }
            """;

    private static final String HYPE_BATCH = """
            {
              "window": "5m",
              "items": [
                {
                  "ticker": "STONKS",
                  "window": "5m",
                  "index": 0.0,
                  "eventsCount": 0,
                  "ratePerMin": 0.0,
                  "velocity": 0.0,
                  "trend": "FLAT",
                  "totals": {"views": 0, "likes": 0, "reposts": 0},
                  "computedAt": "2026-12-09T10:10:00Z"
                }
              ]
            }
            """;

    private static final String ORDERBOOK_JSON = """
            {
              "ticker": "STONKS",
              "lastPriceMinor": 120,
              "bids": [{"priceMinor": 119, "quantity": 5}],
              "asks": [{"priceMinor": 121, "quantity": 7}],
              "asOf": "2026-12-09T10:10:00Z"
            }
            """;

    private static final String PLACED_ORDER_JSON = """
            {
              "orderId": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
              "ticker": "STONKS",
              "side": "BUY",
              "type": "LIMIT",
              "quantity": 10,
              "priceMinor": 119,
              "filledQuantity": 0,
              "avgFillPriceMinor": null,
              "status": "OPEN",
              "createdAt": "2026-12-09T10:09:00Z",
              "updatedAt": "2026-12-09T10:09:00Z"
            }
            """;

    private static final String PLACED_SELL_ORDER_JSON = """
            {
              "orderId": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
              "ticker": "STONKS",
              "side": "SELL",
              "type": "LIMIT",
              "quantity": 10,
              "priceMinor": 121,
              "filledQuantity": 0,
              "avgFillPriceMinor": null,
              "status": "OPEN",
              "createdAt": "2026-12-09T10:09:00Z",
              "updatedAt": "2026-12-09T10:09:00Z"
            }
            """;

    private static final String RESTING_ORDERS_JSON = """
            [
              {
                "orderId": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
                "ticker": "STONKS",
                "side": "BUY",
                "type": "LIMIT",
                "quantity": 10,
                "priceMinor": 119,
                "filledQuantity": 0,
                "avgFillPriceMinor": null,
                "status": "OPEN",
                "createdAt": "2026-12-09T10:09:00Z",
                "updatedAt": "2026-12-09T10:09:00Z"
              },
              {
                "orderId": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
                "ticker": "STONKS",
                "side": "SELL",
                "type": "LIMIT",
                "quantity": 10,
                "priceMinor": 121,
                "filledQuantity": 0,
                "avgFillPriceMinor": null,
                "status": "OPEN",
                "createdAt": "2026-12-09T10:09:00Z",
                "updatedAt": "2026-12-09T10:09:00Z"
              }
            ]
            """;

    /** The ask half only: the bid at 119 is partially filled, so it reports under PARTIALLY_FILLED. */
    private static final String RESTING_ASK_ONLY_JSON = """
            [
              {
                "orderId": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
                "ticker": "STONKS",
                "side": "SELL",
                "type": "LIMIT",
                "quantity": 10,
                "priceMinor": 121,
                "filledQuantity": 0,
                "avgFillPriceMinor": null,
                "status": "OPEN",
                "createdAt": "2026-12-09T10:09:00Z",
                "updatedAt": "2026-12-09T10:09:00Z"
              }
            ]
            """;

    /** A level that is 90 % filled: still resting, but no longer the size the plan wants. */
    private static final String PARTIALLY_FILLED_ORDERS_JSON = """
            [
              {
                "orderId": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
                "ticker": "STONKS",
                "side": "BUY",
                "type": "LIMIT",
                "quantity": 10,
                "priceMinor": 119,
                "filledQuantity": 9,
                "avgFillPriceMinor": 119,
                "status": "PARTIALLY_FILLED",
                "createdAt": "2026-12-09T10:09:00Z",
                "updatedAt": "2026-12-09T10:09:30Z"
              }
            ]
            """;

    private static final String DELISTED_OPEN_ORDER_JSON = """
            [
              {
                "orderId": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
                "ticker": "STONKS",
                "side": "BUY",
                "type": "LIMIT",
                "quantity": 10,
                "priceMinor": 119,
                "filledQuantity": 0,
                "avgFillPriceMinor": null,
                "status": "OPEN",
                "createdAt": "2026-12-09T10:09:00Z",
                "updatedAt": "2026-12-09T10:09:00Z"
              }
            ]
            """;

    private static final String CANCELLED_ORDER_JSON = """
            {
              "orderId": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
              "ticker": "STONKS",
              "side": "BUY",
              "type": "LIMIT",
              "quantity": 10,
              "priceMinor": 119,
              "filledQuantity": 0,
              "avgFillPriceMinor": null,
              "status": "CANCELLED",
              "createdAt": "2026-12-09T10:09:00Z",
              "updatedAt": "2026-12-09T10:09:20Z"
            }
            """;

    private static String portfolio(long quantity) {
        return portfolio(quantity, 100_000_000L, 0L);
    }

    private static String portfolio(long quantity, long balanceMinor, long reservedMinor) {
        return """
                {
                  "playerId": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
                  "displayName": "market-maker",
                  "balanceMinor": %d,
                  "reservedMinor": %d,
                  "positions": [
                    {"ticker": "STONKS", "quantity": %d, "reservedQuantity": 0, "avgPriceMinor": 120}
                  ]
                }
                """.formatted(balanceMinor, reservedMinor, quantity);
    }

    private static final String EMPTY_PORTFOLIO = """
            {
              "playerId": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
              "displayName": "market-maker",
              "balanceMinor": 100000000,
              "reservedMinor": 0,
              "positions": []
            }
            """;

    @RegisterExtension
    static final WireMockExtension API = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private MarketMakerProperties properties() {
        return properties(1, 10);
    }

    private MarketMakerProperties properties(int levels, int levelSize) {
        String baseUrl = API.getRuntimeInfo().getHttpBaseUrl();
        return new MarketMakerProperties(
                baseUrl,
                baseUrl,
                "test-mm-api-key",
                5000,
                1000,
                1,
                levels,
                levelSize,
                0.0,
                10.0,
                0.4,
                0.5,
                6.0,
                1,
                0.0,
                20000,
                "5m",
                31_536_000,
                5000,
                500,
                1500,
                30,
                1000,
                60,
                0.0,
                5,
                60_000,
                30_000);
    }

    private QuotingEngine engine() {
        return engine(properties());
    }

    private QuotingEngine engine(MarketMakerProperties properties) {
        HttpTransport transport = new HttpTransport(
                HttpClientConfig.newHttpClient(properties.connectTimeoutMs()),
                HttpClientConfig.newJsonMapper());
        TimeSource time = TimeSource.SYSTEM;
        return new QuotingEngine(
                new ExchangeClient(properties, transport,
                        new RequestPacer(properties.maxRequestsPerSecond(), time), time),
                new MarketDataClient(properties, transport, time),
                QuotingStrategy.from(properties),
                new MarketMakerMetrics(registry),
                properties,
                time);
    }

    private void stubQuotedTicker(String openOrders, String partiallyFilled) {
        API.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(okJson(TRADING_INSTRUMENTS)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson(openOrders)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED"))
                .willReturn(okJson(partiallyFilled)));
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(portfolio(1000))));
        API.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson(HYPE_BATCH)));
        API.stubFor(get(urlPathEqualTo("/api/orderbook/STONKS")).willReturn(okJson(ORDERBOOK_JSON)));
        API.stubFor(post(urlEqualTo("/api/orders")).willReturn(
                aResponse().withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody(PLACED_ORDER_JSON)));
    }

    @Test
    void largeUniverseUsesSingleOpenOrdersReadAndCrossTickerBatchPlace() {
        int count = 12;
        StringBuilder instruments = new StringBuilder("[");
        StringBuilder positions = new StringBuilder();
        StringBuilder hype = new StringBuilder("{\"window\":\"1m\",\"items\":[");
        for (int i = 0; i < count; i++) {
            String ticker = "T" + String.format("%02d", i);
            if (i > 0) {
                instruments.append(',');
                positions.append(',');
                hype.append(',');
            }
            instruments.append("""
                    {"ticker":"%s","memeId":"22222222-2222-2222-2222-222222222222",
                     "status":"TRADING","lastPriceMinor":120,"initialPriceMinor":120,
                     "totalShares":10000,"listedAt":"2026-12-09T10:00:00Z"}""".formatted(ticker));
            positions.append("""
                    {"ticker":"%s","quantity":1000,"reservedQuantity":0,"avgPriceMinor":120}""".formatted(ticker));
            hype.append("""
                    {"ticker":"%s","window":"1m","index":0.0,"velocity":1.0,
                     "computedAt":"2026-12-09T10:10:00Z"}""".formatted(ticker));
        }
        instruments.append(']');
        hype.append("]}");

        API.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(okJson(instruments.toString())));
        API.stubFor(get(urlPathEqualTo("/api/orders/open")).willReturn(okJson("[]")));
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson("""
                {"playerId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","displayName":"market-maker",
                 "balanceMinor":100000000,"reservedMinor":0,"positions":[%s]}
                """.formatted(positions))));
        API.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson(hype.toString())));
        StringBuilder results = new StringBuilder("[");
        for (int i = 0; i < count * 2; i++) {
            if (i > 0) {
                results.append(',');
            }
            results.append("""
                    {"index":%d,"success":true,"order":%s,"errorCode":null,"errorMessage":null}"""
                    .formatted(i, PLACED_ORDER_JSON));
        }
        results.append(']');
        API.stubFor(post(urlEqualTo("/api/orders/batch")).willReturn(
                aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(results.toString())));

        engine().runCycle();

        API.verify(1, getRequestedFor(urlPathEqualTo("/api/orders/open")));
        API.verify(0, getRequestedFor(urlPathEqualTo("/api/orders")));
        API.verify(1, postRequestedFor(urlEqualTo("/api/orders/batch")));
        API.verify(0, postRequestedFor(urlEqualTo("/api/orders")));
        API.verify(0, deleteRequestedFor(anyUrl()));
        assertThat(registry.get("mm.orders.placed")
                .tags("side", "BUY", "result", "success").counter().count()).isEqualTo((double) count);
        assertThat(registry.get("mm.orders.placed")
                .tags("side", "SELL", "result", "success").counter().count()).isEqualTo((double) count);
    }

    @Test
    void multiLevelRepriceUsesSingleBatchPlaceCall() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(post(urlEqualTo("/api/orders/batch")).willReturn(
                aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                [
                                  {"index":0,"success":true,"order":%s},
                                  {"index":1,"success":true,"order":%s},
                                  {"index":2,"success":true,"order":%s},
                                  {"index":3,"success":true,"order":%s},
                                  {"index":4,"success":true,"order":%s},
                                  {"index":5,"success":true,"order":%s}
                                ]
                                """.formatted(PLACED_ORDER_JSON, PLACED_ORDER_JSON, PLACED_ORDER_JSON,
                                PLACED_SELL_ORDER_JSON, PLACED_SELL_ORDER_JSON, PLACED_SELL_ORDER_JSON))));

        engine(properties(3, 10)).runCycle();

        API.verify(1, postRequestedFor(urlEqualTo("/api/orders/batch")));
        API.verify(0, postRequestedFor(urlEqualTo("/api/orders")));
        assertThat(registry.get("mm.orders.placed")
                .tags("side", "BUY", "result", "success").counter().count()).isEqualTo(3.0);
        assertThat(registry.get("mm.orders.placed")
                .tags("side", "SELL", "result", "success").counter().count()).isEqualTo(3.0);
    }

    @Test
    void newTradingInstrumentGetsOneBidAndOneAsk() {
        stubQuotedTicker("[]", "[]");

        engine().runCycle();

        API.verify(2, postRequestedFor(urlEqualTo("/api/orders")));
        API.verify(postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\":\"BUY\".*"))
                .withRequestBody(matching(".*\"priceMinor\":119.*"))
                .withRequestBody(matching(".*\"quantity\":10.*")));
        API.verify(postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\":\"SELL\".*"))
                .withRequestBody(matching(".*\"priceMinor\":121.*")));
        API.verify(2, postRequestedFor(urlEqualTo("/api/orders"))
                .withHeader("Idempotency-Key",
                        matching("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")));
        API.verify(1, getRequestedFor(urlPathEqualTo("/api/hype")));
        API.verify(0, getRequestedFor(urlPathEqualTo("/api/orderbook/STONKS")));
        API.verify(0, deleteRequestedFor(anyUrl()));

        assertThat(registry.get("mm.orders.placed")
                .tags("side", "BUY", "result", "success")
                .counter().count()).isEqualTo(1.0);
        assertThat(registry.get("mm.orders.placed")
                .tags("side", "SELL", "result", "success")
                .counter().count()).isEqualTo(1.0);
        assertThat(registry.get("mm.fair.price").tag("ticker", "STONKS").gauge().value()).isEqualTo(120.0);
        assertThat(registry.get("mm.cycle.finished").tag("result", "ok").counter().count()).isEqualTo(1.0);
    }

    @Test
    void unchangedFairAndMatchingRestingOrdersDoNotChurn() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(portfolio(10))));

        QuotingEngine engine = engine();
        engine.runCycle();

        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson(RESTING_ORDERS_JSON)));
        engine.runCycle();

        API.verify(2, postRequestedFor(urlEqualTo("/api/orders")));
        API.verify(0, deleteRequestedFor(anyUrl()));
        assertThat(registry.get("mm.inventory").tag("ticker", "STONKS").gauge().value()).isEqualTo(10.0);
    }

    @Test
    void partialFillIsToppedUpInsteadOfCountedAsInSync() {
        stubQuotedTicker("[]", "[]");

        QuotingEngine engine = engine();
        engine.runCycle();

        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED"))
                .willReturn(okJson(PARTIALLY_FILLED_ORDERS_JSON)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson(RESTING_ASK_ONLY_JSON)));
        API.stubFor(delete(urlEqualTo("/api/orders/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"))
                .willReturn(okJson(CANCELLED_ORDER_JSON)));
        API.stubFor(delete(urlEqualTo("/api/orders/bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"))
                .willReturn(okJson(CANCELLED_ORDER_JSON)));

        engine.runCycle();

        // A level with 9 of 10 filled is not the depth the plan asks for: replace both levels.
        API.verify(2, deleteRequestedFor(anyUrl()));
        API.verify(4, postRequestedFor(urlEqualTo("/api/orders")));
    }

    @Test
    void fairPriceIgnoresCheapLastTradeAndStaysAnchoredToListing() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(get(urlPathEqualTo("/api/orderbook/STONKS")).willReturn(okJson(CHEAP_MARKET_ORDERBOOK)));

        engine().runCycle();

        API.verify(postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\":\"BUY\".*"))
                .withRequestBody(matching(".*\"priceMinor\":119.*")));
        API.verify(postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\":\"SELL\".*"))
                .withRequestBody(matching(".*\"priceMinor\":121.*")));
        assertThat(registry.get("mm.fair.price").tag("ticker", "STONKS").gauge().value()).isEqualTo(120.0);
    }

    @Test
    void positionAtTheCapSuppressesTheSideThatWouldGrowIt() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(portfolio(20000))));

        engine().runCycle();

        API.verify(1, postRequestedFor(urlEqualTo("/api/orders")));
        API.verify(0, postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\":\"BUY\".*")));
    }

    @Test
    void permanentRejectionBacksTheTickerOffInsteadOfRetryingEveryCycle() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(post(urlEqualTo("/api/orders")).willReturn(
                aResponse().withStatus(422)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("{\"code\":\"INSUFFICIENT_FUNDS\",\"detail\":\"no funds\"}")));

        QuotingEngine engine = engine();
        engine.runCycle();
        engine.runCycle();

        // A 422 is permanent; retrying the whole cancel/replace every 5 s only adds load.
        API.verify(1, postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"BUY\".*")));
        API.verify(1, postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"SELL\".*")));
        assertThat(registry.get("mm.quote.failures").tag("code", "INSUFFICIENT_FUNDS").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void buyRejectionStillPlacesAsksSoSellersKeepLiquidity() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"BUY\".*"))
                .willReturn(aResponse().withStatus(422)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("{\"code\":\"INSUFFICIENT_FUNDS\",\"detail\":\"no funds\"}")));
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"SELL\".*"))
                .willReturn(okJson(PLACED_SELL_ORDER_JSON)));

        engine().runCycle();

        API.verify(1, postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"SELL\".*"))
                .withRequestBody(matching(".*\"priceMinor\"\\s*:\\s*121.*")));
    }

    @Test
    void bidSizeIsCappedByAvailableCashWhileAsksRemainFullSize() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(get(urlPathEqualTo("/api/portfolio"))
                .willReturn(okJson(portfolio(1000, 500, 0))));

        engine().runCycle();

        // 500 minor at a 10% target-budget cash buffer buys three shares at 119 + fees.
        API.verify(1, postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"BUY\".*"))
                .withRequestBody(matching(".*\"quantity\"\\s*:\\s*3[,}].*")));
        API.verify(1, postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"SELL\".*"))
                .withRequestBody(matching(".*\"quantity\"\\s*:\\s*10[,}].*")));
    }

    @Test
    void failedPortfolioReadKeepsThePreviousInventory() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(portfolio(10))));

        QuotingEngine engine = engine();
        engine.runCycle();
        assertThat(registry.get("mm.inventory").tag("ticker", "STONKS").gauge().value()).isEqualTo(10.0);

        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(
                aResponse().withStatus(503).withHeader("Content-Type", "application/problem+json")));
        engine.runCycle();

        // Never replace the authoritative position with an approximation from the order history.
        assertThat(registry.get("mm.inventory").tag("ticker", "STONKS").gauge().value()).isEqualTo(10.0);
        assertThat(registry.get("mm.inventory.unavailable").counter().count()).isEqualTo(1.0);
    }

    @Test
    void ordersThisInstanceNeverPlacedStopQuotingForThatTicker() {
        stubQuotedTicker("[]", "[]");

        QuotingEngine engine = engine();
        engine.runCycle();

        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson("""
                        [
                          {"orderId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","ticker":"STONKS","side":"BUY",
                           "type":"LIMIT","quantity":10,"priceMinor":119,"filledQuantity":0,
                           "status":"OPEN","createdAt":"2026-12-09T10:09:00Z",
                           "updatedAt":"2026-12-09T10:09:00Z"},
                          {"orderId":"ffffffff-ffff-ffff-ffff-ffffffffffff","ticker":"STONKS","side":"SELL",
                           "type":"LIMIT","quantity":10,"priceMinor":121,"filledQuantity":0,
                           "status":"OPEN","createdAt":"2099-01-01T00:00:00Z",
                           "updatedAt":"2099-01-01T00:00:00Z"}
                        ]
                        """)));
        engine.runCycle();

        // The unknown order was created after this process started: another replica is quoting.
        API.verify(0, deleteRequestedFor(anyUrl()));
        API.verify(2, postRequestedFor(urlEqualTo("/api/orders")));
        assertThat(registry.get("mm.foreign.quotes").counter().count()).isEqualTo(1.0);
    }

    @Test
    void delistedInstrumentCancelsOpenOrdersAndStopsQuoting() {
        API.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(okJson(DELISTED_INSTRUMENTS)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson(DELISTED_OPEN_ORDER_JSON)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED"))
                .willReturn(okJson("[]")));
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(EMPTY_PORTFOLIO)));
        API.stubFor(delete(urlEqualTo("/api/orders/bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"))
                .willReturn(okJson(CANCELLED_ORDER_JSON)));

        engine().runCycle();

        API.verify(1, deleteRequestedFor(urlEqualTo("/api/orders/bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")));
        API.verify(0, postRequestedFor(anyUrl()));
        API.verify(0, getRequestedFor(urlPathEqualTo("/api/hype")));
        API.verify(0, getRequestedFor(urlPathEqualTo("/api/orderbook/STONKS")));
    }

    @Test
    void vanishedInstrumentAlsoCancelsOpenOrders() {
        API.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(okJson("[]")));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson(DELISTED_OPEN_ORDER_JSON)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED"))
                .willReturn(okJson("[]")));
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(EMPTY_PORTFOLIO)));
        API.stubFor(delete(urlEqualTo("/api/orders/bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"))
                .willReturn(okJson(CANCELLED_ORDER_JSON)));

        engine().runCycle();

        API.verify(1, deleteRequestedFor(urlEqualTo("/api/orders/bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")));
        API.verify(0, postRequestedFor(anyUrl()));
        assertThat(registry.getMeters()).noneMatch(meter -> meter.getId().getName().equals("mm.fair.price"));
    }

    @Test
    void hypeOutageFallsBackToZeroHypeInsteadOfFailingTheCycle() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(
                aResponse().withStatus(503).withHeader("Content-Type", "application/problem+json")));

        engine().runCycle();

        API.verify(2, postRequestedFor(urlEqualTo("/api/orders")));
        assertThat(registry.get("mm.fair.price").tag("ticker", "STONKS").gauge().value()).isEqualTo(120.0);
    }

    @Test
    void failingCycleIsLoggedWithItsExceptionAndCounted() {
        API.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(
                aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{not json")));

        engine().runCycle();

        assertThat(registry.get("mm.cycle.finished").tag("result", "failed").counter().count()).isEqualTo(1.0);
    }

    @Test
    void rateLimitedPlacementDefersTheRestOfTheCycle() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(post(urlEqualTo("/api/orders")).willReturn(
                aResponse().withStatus(429)
                        .withHeader("Retry-After", "1")
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("{\"code\":\"RATE_LIMITED\"}")));

        engine().runCycle();

        // The 429 stops the cycle instead of hammering the exchange with the remaining levels, and it
        // is counted as a deferred cycle rather than as a quoting failure that would trip the backoff.
        API.verify(1, postRequestedFor(urlEqualTo("/api/orders")));
        assertThat(registry.get("mm.cycle.finished").tag("result", "rate_limited").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("mm.orders.placed").tags("side", "BUY", "result", "error")
                .counter().count()).isEqualTo(1.0);
        assertThat(registry.find("mm.quote.failures").counters()).isEmpty();
    }

    @Test
    void partialPlacementInterruptedByRateLimitIsTrackedAndNotFlaggedAsForeign() {
        FakeTimeSource time = new FakeTimeSource();
        MarketMakerProperties props = properties();
        HttpTransport transport = new HttpTransport(
                HttpClientConfig.newHttpClient(props.connectTimeoutMs()),
                HttpClientConfig.newJsonMapper());
        QuotingEngine engine = new QuotingEngine(
                new ExchangeClient(props, transport, new RequestPacer(props.maxRequestsPerSecond(), time), time),
                new MarketDataClient(props, transport, time),
                QuotingStrategy.from(props),
                new MarketMakerMetrics(registry),
                props,
                time);

        stubQuotedTicker("[]", "[]");
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"BUY\".*"))
                .willReturn(okJson("""
                        {
                          "orderId": "11111111-1111-1111-1111-111111111111",
                          "ticker": "STONKS",
                          "side": "BUY",
                          "type": "LIMIT",
                          "quantity": 10,
                          "priceMinor": 119,
                          "filledQuantity": 0,
                          "status": "OPEN",
                          "createdAt": "2099-01-01T00:00:00Z",
                          "updatedAt": "2099-01-01T00:00:00Z"
                        }
                        """)));
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"SELL\".*"))
                .willReturn(aResponse().withStatus(429)
                        .withHeader("Retry-After", "1")
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("{\"code\":\"RATE_LIMITED\"}")));

        engine.runCycle();
        assertThat(registry.get("mm.cycle.finished").tag("result", "rate_limited").counter().count()).isEqualTo(1.0);

        time.advance(Duration.ofSeconds(2));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson("""
                        [
                          {
                            "orderId": "11111111-1111-1111-1111-111111111111",
                            "ticker": "STONKS",
                            "side": "BUY",
                            "type": "LIMIT",
                            "quantity": 10,
                            "priceMinor": 119,
                            "filledQuantity": 0,
                            "status": "OPEN",
                            "createdAt": "2099-01-01T00:00:00Z",
                            "updatedAt": "2099-01-01T00:00:00Z"
                          }
                        ]
                        """)));
        API.stubFor(delete(urlEqualTo("/api/orders/11111111-1111-1111-1111-111111111111"))
                .willReturn(okJson(CANCELLED_ORDER_JSON)));
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"SELL\".*"))
                .willReturn(okJson("""
                        {
                          "orderId": "22222222-2222-2222-2222-222222222222",
                          "ticker": "STONKS",
                          "side": "SELL",
                          "type": "LIMIT",
                          "quantity": 10,
                          "priceMinor": 121,
                          "filledQuantity": 0,
                          "status": "OPEN",
                          "createdAt": "2099-01-01T00:00:01Z",
                          "updatedAt": "2099-01-01T00:00:01Z"
                        }
                        """)));

        engine.runCycle();

        API.verify(1, deleteRequestedFor(urlEqualTo("/api/orders/11111111-1111-1111-1111-111111111111")));
        assertThat(registry.get("mm.foreign.quotes").counter().count()).isZero();
    }

    @Test
    void uncertainPlacementTimeoutThatCommittedIsAdoptedInsteadOfFlaggedAsForeign() {
        FakeTimeSource time = new FakeTimeSource();
        MarketMakerProperties props = properties();
        HttpTransport transport = new HttpTransport(
                HttpClientConfig.newHttpClient(props.connectTimeoutMs()),
                HttpClientConfig.newJsonMapper());
        QuotingEngine engine = new QuotingEngine(
                new ExchangeClient(props, transport, new RequestPacer(props.maxRequestsPerSecond(), time), time),
                new MarketDataClient(props, transport, time),
                QuotingStrategy.from(props),
                new MarketMakerMetrics(registry),
                props,
                time);

        stubQuotedTicker("[]", "[]");
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"BUY\".*"))
                .willReturn(okJson("""
                        {
                          "orderId": "11111111-1111-1111-1111-111111111111",
                          "ticker": "STONKS",
                          "side": "BUY",
                          "type": "LIMIT",
                          "quantity": 10,
                          "priceMinor": 119,
                          "filledQuantity": 0,
                          "status": "OPEN",
                          "createdAt": "2026-12-21T08:00:00Z",
                          "updatedAt": "2026-12-21T08:00:00Z"
                        }
                        """)));
        // Simulate server committing SELL before returning 503 (ExchangeApiException.Unavailable).
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"SELL\".*"))
                .willReturn(aResponse().withStatus(503)));

        engine.runCycle();

        // Advance past the 1-second failure backoff triggered by the 503 on SELL.
        time.advance(Duration.ofSeconds(2));
        String committedSellCreatedAt = time.now().toString();
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson("""
                        [
                          {
                            "orderId": "11111111-1111-1111-1111-111111111111",
                            "ticker": "STONKS",
                            "side": "BUY",
                            "type": "LIMIT",
                            "quantity": 10,
                            "priceMinor": 119,
                            "filledQuantity": 0,
                            "status": "OPEN",
                            "createdAt": "2026-12-21T08:00:00Z",
                            "updatedAt": "2026-12-21T08:00:00Z"
                          },
                          {
                            "orderId": "33333333-3333-3333-3333-333333333333",
                            "ticker": "STONKS",
                            "side": "SELL",
                            "type": "LIMIT",
                            "quantity": 10,
                            "priceMinor": 121,
                            "filledQuantity": 0,
                            "status": "OPEN",
                            "createdAt": "%s",
                            "updatedAt": "%s"
                          }
                        ]
                        """.formatted(committedSellCreatedAt, committedSellCreatedAt))));
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\"\\s*:\\s*\"SELL\".*"))
                .willReturn(okJson("""
                        {
                          "orderId": "44444444-4444-4444-4444-444444444444",
                          "ticker": "STONKS",
                          "side": "SELL",
                          "type": "LIMIT",
                          "quantity": 10,
                          "priceMinor": 121,
                          "filledQuantity": 0,
                          "status": "OPEN",
                          "createdAt": "%s",
                          "updatedAt": "%s"
                        }
                        """.formatted(committedSellCreatedAt, committedSellCreatedAt))));

        engine.runCycle();

        assertThat(registry.get("mm.foreign.quotes").counter().count()).isZero();
        // Both BUY and committed SELL match the plan exactly, so no cancel/replace churn happens.
        API.verify(0, deleteRequestedFor(anyUrl()));
    }

    @Test
    void coldStartPortfolioOutageSkipsQuotingUntilFirstSnapshot() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(get(urlPathEqualTo("/api/portfolio"))
                .willReturn(aResponse().withStatus(503)));

        QuotingEngine engine = engine();
        engine.runCycle();
        engine.runCycle();

        API.verify(0, postRequestedFor(urlEqualTo("/api/orders")));
        API.verify(0, getRequestedFor(urlPathEqualTo("/api/hype")));
        assertThat(registry.get("mm.inventory.unavailable").counter().count()).isEqualTo(2.0);

        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(portfolio(1000))));
        engine.runCycle();

        API.verify(2, postRequestedFor(urlEqualTo("/api/orders")));
        assertThat(registry.get("mm.cycle.finished").tag("result", "ok").counter().count()).isEqualTo(3.0);
    }

    @Test
    void zeroInventoryQuotesOnlyBuySide() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(portfolio(0))));

        engine().runCycle();

        API.verify(1, postRequestedFor(urlEqualTo("/api/orders")));
        API.verify(postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\":\"BUY\".*"))
                .withRequestBody(matching(".*\"priceMinor\":119.*"))
                .withRequestBody(matching(".*\"quantity\":10.*")));
        API.verify(0, postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"side\":\"SELL\".*")));
    }

    @Test
    void failedCancelAbortsPlacementAndBacksOffTicker() {
        stubQuotedTicker("[]", "[]");
        String mismatchedOrders = """
                [
                  {
                    "orderId": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
                    "ticker": "STONKS",
                    "side": "BUY",
                    "type": "LIMIT",
                    "quantity": 10,
                    "priceMinor": 118,
                    "filledQuantity": 0,
                    "status": "OPEN",
                    "createdAt": "2026-12-09T10:00:00Z",
                    "updatedAt": "2026-12-09T10:00:00Z"
                  },
                  {
                    "orderId": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
                    "ticker": "STONKS",
                    "side": "SELL",
                    "type": "LIMIT",
                    "quantity": 10,
                    "priceMinor": 122,
                    "filledQuantity": 0,
                    "status": "OPEN",
                    "createdAt": "2026-12-09T10:00:00Z",
                    "updatedAt": "2026-12-09T10:00:00Z"
                  }
                ]
                """;
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson(mismatchedOrders)));
        API.stubFor(delete(anyUrl()).willReturn(aResponse().withStatus(503)));

        engine().runCycle();

        API.verify(0, postRequestedFor(urlEqualTo("/api/orders")));
        assertThat(registry.get("mm.quote.failures").tag("code", "UPSTREAM_UNAVAILABLE").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("mm.cycle.finished").tag("result", "ok").counter().count()).isEqualTo(1.0);
    }

    @Test
    void unauthorizedPortfolioAbortsCycleWithoutQuoting() {
        stubQuotedTicker("[]", "[]");
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(
                aResponse().withStatus(401)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"UNAUTHORIZED\",\"message\":\"invalid api key\"}")));

        engine().runCycle();

        API.verify(0, postRequestedFor(urlEqualTo("/api/orders")));
        API.verify(0, getRequestedFor(urlPathEqualTo("/api/hype")));
        assertThat(registry.get("mm.cycle.finished").tag("result", "unauthorized").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("mm.cycle.finished").tag("result", "failed").counter().count()).isZero();
    }

    @Test
    void tradingTickerWithoutUsableBasePriceCancelsOpenOrders() {
        API.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(okJson("""
                [
                  {
                    "ticker": "STONKS",
                    "memeId": "22222222-2222-2222-2222-222222222222",
                    "status": "TRADING",
                    "lastPriceMinor": 0,
                    "initialPriceMinor": 0,
                    "totalShares": 10000,
                    "listedAt": "2026-12-09T10:00:00Z"
                  }
                ]
                """)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson(DELISTED_OPEN_ORDER_JSON)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED"))
                .willReturn(okJson("[]")));
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(EMPTY_PORTFOLIO)));
        API.stubFor(delete(urlEqualTo("/api/orders/bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"))
                .willReturn(okJson(CANCELLED_ORDER_JSON)));

        engine().runCycle();

        API.verify(1, deleteRequestedFor(anyUrl()));
        API.verify(0, postRequestedFor(urlEqualTo("/api/orders")));
        API.verify(0, getRequestedFor(urlPathEqualTo("/api/hype")));
        assertThat(registry.find("mm.fair.price").tag("ticker", "STONKS").gauge()).isNull();
    }

    @Test
    void rateLimitedCancelDuringDelistingIsCountedAsRateLimitedCycle() {
        API.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(okJson(DELISTED_INSTRUMENTS)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson(DELISTED_OPEN_ORDER_JSON)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED"))
                .willReturn(okJson("[]")));
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson(EMPTY_PORTFOLIO)));
        API.stubFor(delete(anyUrl()).willReturn(aResponse().withStatus(429)
                .withHeader("Retry-After", "1")));

        engine().runCycle();

        API.verify(1, deleteRequestedFor(anyUrl()));
        API.verify(0, postRequestedFor(urlEqualTo("/api/orders")));
        assertThat(registry.get("mm.cycle.finished").tag("result", "rate_limited").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("mm.cycle.finished").tag("result", "ok").counter().count()).isZero();
    }

    @Test
    void tickersMissingAQuoteSideAreRepricedBeforeFullyQuotedHighHypeTickers() {
        API.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(okJson("""
                [
                  {"ticker":"AAAA","memeId":"22222222-2222-2222-2222-222222222222",
                   "status":"TRADING","lastPriceMinor":120,"initialPriceMinor":120,
                   "totalShares":10000,"listedAt":"2026-12-09T10:00:00Z"},
                  {"ticker":"ZZZZ","memeId":"33333333-3333-3333-3333-333333333333",
                   "status":"TRADING","lastPriceMinor":120,"initialPriceMinor":120,
                   "totalShares":10000,"listedAt":"2026-12-09T10:00:00Z"}
                ]
                """)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .willReturn(okJson("""
                        [
                          {"orderId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","ticker":"AAAA","side":"BUY",
                           "type":"LIMIT","quantity":5,"priceMinor":119,"filledQuantity":0,
                           "status":"OPEN","createdAt":"2026-12-09T10:09:00Z",
                           "updatedAt":"2026-12-09T10:09:00Z"},
                          {"orderId":"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb","ticker":"AAAA","side":"SELL",
                           "type":"LIMIT","quantity":5,"priceMinor":121,"filledQuantity":0,
                           "status":"OPEN","createdAt":"2026-12-09T10:09:00Z",
                           "updatedAt":"2026-12-09T10:09:00Z"},
                          {"orderId":"cccccccc-cccc-cccc-cccc-cccccccccccc","ticker":"ZZZZ","side":"BUY",
                           "type":"LIMIT","quantity":5,"priceMinor":119,"filledQuantity":0,
                           "status":"OPEN","createdAt":"2026-12-09T10:09:00Z",
                           "updatedAt":"2026-12-09T10:09:00Z"}
                        ]
                        """)));
        API.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED"))
                .willReturn(okJson("[]")));
        API.stubFor(get(urlPathEqualTo("/api/portfolio")).willReturn(okJson("""
                {
                  "playerId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
                  "displayName":"market-maker",
                  "balanceMinor":100000000,
                  "reservedMinor":0,
                  "positions":[
                    {"ticker":"AAAA","quantity":1000,"reservedQuantity":0,"avgPriceMinor":120},
                    {"ticker":"ZZZZ","quantity":1000,"reservedQuantity":0,"avgPriceMinor":120}
                  ]
                }
                """)));
        API.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson("""
                {
                  "window":"5m",
                  "items":[
                    {"ticker":"AAAA","window":"5m","index":100.0,"eventsCount":0,"ratePerMin":0.0,
                     "velocity":0.0,"trend":"FLAT","totals":{"views":0,"likes":0,"reposts":0},
                     "computedAt":"2026-12-09T10:10:00Z"},
                    {"ticker":"ZZZZ","window":"5m","index":0.0,"eventsCount":0,"ratePerMin":0.0,
                     "velocity":0.0,"trend":"FLAT","totals":{"views":0,"likes":0,"reposts":0},
                     "computedAt":"2026-12-09T10:10:00Z"}
                  ]
                }
                """)));
        API.stubFor(get(urlPathEqualTo("/api/orderbook/AAAA")).willReturn(okJson(ORDERBOOK_JSON)));
        API.stubFor(get(urlPathEqualTo("/api/orderbook/ZZZZ")).willReturn(okJson(ORDERBOOK_JSON)));
        API.stubFor(delete(anyUrl()).willReturn(okJson(CANCELLED_ORDER_JSON)));
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"ticker\"\\s*:\\s*\"ZZZZ\".*"))
                .willReturn(okJson(PLACED_ORDER_JSON)));
        API.stubFor(post(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"ticker\"\\s*:\\s*\"AAAA\".*"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")));

        engine().runCycle();

        // ZZZZ has no asks, so it must be quoted before the high-hype AAAA ticker consumes the budget.
        API.verify(2, postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"ticker\"\\s*:\\s*\"ZZZZ\".*")));
        API.verify(1, postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"ticker\"\\s*:\\s*\"AAAA\".*")));
        API.verify(3, deleteRequestedFor(anyUrl()));
        assertThat(registry.get("mm.cycle.finished").tag("result", "rate_limited").counter().count())
                .isEqualTo(1.0);
    }
}
