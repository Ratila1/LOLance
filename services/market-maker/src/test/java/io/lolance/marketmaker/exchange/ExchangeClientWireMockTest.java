package io.lolance.marketmaker.exchange;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.lolance.marketmaker.config.MarketMakerProperties;
import io.lolance.marketmaker.exchange.model.Instrument;
import io.lolance.marketmaker.exchange.model.Order;
import io.lolance.marketmaker.exchange.model.OrderType;
import io.lolance.marketmaker.exchange.model.PlaceOrderRequest;
import io.lolance.marketmaker.exchange.model.Side;
import io.lolance.marketmaker.http.Deadline;
import io.lolance.marketmaker.http.HttpClientConfig;
import io.lolance.marketmaker.http.HttpTransport;
import io.lolance.marketmaker.http.RequestPacer;
import io.lolance.marketmaker.time.FakeTimeSource;
import io.lolance.marketmaker.time.TimeSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeClientWireMockTest {

    private static final String API_KEY = "test-mm-api-key";
    private static final String ORDER_ID = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";

    private static final String INSTRUMENTS_JSON = """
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

    private static final String ORDER_JSON = """
            {
              "orderId": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
              "ticker": "STONKS",
              "side": "BUY",
              "type": "LIMIT",
              "quantity": 10,
              "priceMinor": 120,
              "filledQuantity": 0,
              "avgFillPriceMinor": null,
              "status": "OPEN",
              "createdAt": "2026-12-09T10:09:00Z",
              "updatedAt": "2026-12-09T10:09:00Z"
            }
            """;

    @RegisterExtension
    static final WireMockExtension EXCHANGE = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private ExchangeClient client() {
        return client(properties(EXCHANGE.getRuntimeInfo().getHttpBaseUrl(), 30));
    }

    private static MarketMakerProperties properties(String exchangeUrl, long maxBackoffSeconds) {
        return new MarketMakerProperties(
                exchangeUrl,
                exchangeUrl,
                API_KEY,
                5000,
                1000,
                1,
                1,
                10,
                0.5,
                10.0,
                0.4,
                0.5,
                6.0,
                1,
                0.2,
                20000,
                "5m",
                600,
                5000,
                500,
                1500,
                maxBackoffSeconds,
                1000,
                60,
                0.0,
                5,
                60_000,
                30_000);
    }

    private static ExchangeClient client(MarketMakerProperties properties) {
        return new ExchangeClient(
                properties,
                new HttpTransport(HttpClientConfig.newHttpClient(properties.connectTimeoutMs()),
                        HttpClientConfig.newJsonMapper()),
                new RequestPacer(properties.maxRequestsPerSecond(), TimeSource.SYSTEM),
                TimeSource.SYSTEM);
    }

    private static Deadline deadline() {
        return Deadline.after(Duration.ofSeconds(10), TimeSource.SYSTEM);
    }

    @Test
    void sendsApiKeyOnReadsAndIdempotencyKeyOnOrderPlacement() {
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments")).willReturn(okJson(INSTRUMENTS_JSON)));
        EXCHANGE.stubFor(post(urlEqualTo("/api/orders")).willReturn(
                aResponse().withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody(ORDER_JSON)));

        ExchangeClient client = client();
        List<Instrument> instruments = client.listInstruments(deadline());
        Order placed = client.placeOrder(
                PlaceOrderRequest.limit("STONKS", Side.BUY, 10, 120),
                "6f7f0f6e-2a4d-4f4c-9f0f-1a2b3c4d5e6f",
                deadline());

        assertThat(instruments).singleElement().satisfies(instrument -> {
            assertThat(instrument.ticker()).isEqualTo("STONKS");
            assertThat(instrument.basePriceMinor()).isEqualTo(120);
            assertThat(instrument.isTrading()).isTrue();
        });
        assertThat(placed.orderId()).isEqualTo(ORDER_ID);
        assertThat(placed.side()).isEqualTo(Side.BUY);
        assertThat(placed.type()).isEqualTo(OrderType.LIMIT);

        EXCHANGE.verify(getRequestedFor(urlEqualTo("/api/instruments"))
                .withHeader("X-API-Key", equalTo(API_KEY)));
        EXCHANGE.verify(postRequestedFor(urlEqualTo("/api/orders"))
                .withHeader("X-API-Key", equalTo(API_KEY))
                .withHeader("Idempotency-Key", equalTo("6f7f0f6e-2a4d-4f4c-9f0f-1a2b3c4d5e6f")));
        EXCHANGE.verify(postRequestedFor(urlEqualTo("/api/orders"))
                .withRequestBody(matching(".*\"ticker\":\"STONKS\".*"))
                .withRequestBody(matching(".*\"side\":\"BUY\".*"))
                .withRequestBody(matching(".*\"type\":\"LIMIT\".*"))
                .withRequestBody(matching(".*\"priceMinor\":120.*")));
    }

    @Test
    void honorsRetryAfterAndDoesNotRetryImmediately() {
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments")).willReturn(
                aResponse().withStatus(429)
                        .withHeader("Content-Type", "application/problem+json")
                        .withHeader("Retry-After", "2")
                        .withHeader("X-RateLimit-Limit", "50")
                        .withHeader("X-RateLimit-Remaining", "0")
                        .withBody("""
                                {"type":"about:blank","title":"Too Many Requests","status":429,
                                 "detail":"Rate limit exceeded","code":"RATE_LIMITED"}
                                """)));

        ExchangeClient client = client();

        assertThatThrownBy(() -> client.listInstruments(deadline()))
                .isInstanceOfSatisfying(ExchangeApiException.RateLimited.class,
                        e -> assertThat(e.retryAfterSeconds()).isEqualTo(2));

        // While the backoff window is open the client fails fast without touching the network.
        assertThatThrownBy(() -> client.listInstruments(deadline()))
                .isInstanceOf(ExchangeApiException.RateLimited.class);

        EXCHANGE.verify(1, getRequestedFor(urlEqualTo("/api/instruments")));
    }

    @Test
    void capsRetryAfterAtConfiguredMaximum() {
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments")).willReturn(
                aResponse().withStatus(429)
                        .withHeader("Content-Type", "application/problem+json")
                        .withHeader("Retry-After", "9999")
                        .withBody("{\"code\":\"RATE_LIMITED\"}")));

        ExchangeClient capped = client(properties(EXCHANGE.getRuntimeInfo().getHttpBaseUrl(), 30));

        assertThatThrownBy(() -> capped.listInstruments(deadline()))
                .isInstanceOfSatisfying(ExchangeApiException.RateLimited.class,
                        e -> assertThat(e.retryAfterSeconds()).isEqualTo(30));
    }

    @Test
    void retryAfterAcceptsAnHttpDate() {
        String httpDate = DateTimeFormatter.RFC_1123_DATE_TIME
                .format(ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(20));
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments")).willReturn(
                aResponse().withStatus(429)
                        .withHeader("Content-Type", "application/problem+json")
                        .withHeader("Retry-After", httpDate)
                        .withBody("{\"code\":\"RATE_LIMITED\"}")));

        assertThatThrownBy(() -> client().listInstruments(deadline()))
                .isInstanceOfSatisfying(ExchangeApiException.RateLimited.class,
                        // An HTTP-date is not a delta-second; without parsing it the client would
                        // wait one second instead of the twenty the exchange asked for.
                        e -> assertThat(e.retryAfterSeconds()).isGreaterThanOrEqualTo(19));
    }

    @Test
    void serverErrorIsRetriedOnceWithTheSameRequest() {
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments"))
                .inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("recovered"));
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments"))
                .inScenario("flaky")
                .whenScenarioStateIs("recovered")
                .willReturn(okJson(INSTRUMENTS_JSON)));

        List<Instrument> instruments = client().listInstruments(deadline());

        assertThat(instruments).hasSize(1);
        EXCHANGE.verify(2, getRequestedFor(urlEqualTo("/api/instruments")));
    }

    @Test
    void persistentServerErrorFailsAfterOneRetry() {
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments")).willReturn(
                aResponse().withStatus(503).withHeader("Content-Type", "application/problem+json")));

        assertThatThrownBy(() -> client().listInstruments(deadline()))
                .isInstanceOfSatisfying(ExchangeApiException.Unavailable.class,
                        e -> assertThat(e.code()).isEqualTo("UPSTREAM_UNAVAILABLE"));

        EXCHANGE.verify(2, getRequestedFor(urlEqualTo("/api/instruments")));
    }

    @Test
    void nullBodyIsAProtocolErrorInsteadOfANullPointerException() {
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments")).willReturn(okJson("null")));

        assertThatThrownBy(() -> client().listInstruments(deadline()))
                .isInstanceOfSatisfying(ExchangeApiException.Unavailable.class,
                        e -> assertThat(e.code()).isEqualTo("NULL_RESPONSE"));
    }

    @Test
    void cancelConflictIsATypedFailureAndDoesNotCrash() {
        EXCHANGE.stubFor(delete(urlEqualTo("/api/orders/" + ORDER_ID))
                .willReturn(aResponse().withStatus(409)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("""
                                {"type":"about:blank","title":"Conflict","status":409,
                                 "detail":"Order cannot be cancelled in status REJECTED",
                                 "code":"ORDER_NOT_CANCELLABLE"}
                                """)));

        assertThatThrownBy(() -> client().cancelOrder(ORDER_ID, deadline()))
                .isInstanceOfSatisfying(ExchangeApiException.Conflict.class,
                        e -> assertThat(e.code()).isEqualTo("ORDER_NOT_CANCELLABLE"));
    }

    @Test
    void readsExactInventoryFromPortfolio() {
        EXCHANGE.stubFor(get(urlEqualTo("/api/portfolio")).willReturn(okJson("""
                {
                  "playerId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
                  "displayName":"market-maker",
                  "balanceMinor":100000000,
                  "reservedMinor":120,
                  "positions":[
                    {"ticker":"STONKS","quantity":995,"reservedQuantity":5,"avgPriceMinor":120}
                  ]
                }
                """)));

        var portfolio = client().getPortfolio(deadline());

        assertThat(portfolio.quantitiesByTicker()).containsEntry("STONKS", 995L);
        assertThat(portfolio.availableQuantitiesByTicker()).containsEntry("STONKS", 990L);
        assertThat(portfolio.reservedQuantitiesByTicker()).containsEntry("STONKS", 5L);
        EXCHANGE.verify(getRequestedFor(urlEqualTo("/api/portfolio"))
                .withHeader("X-API-Key", equalTo(API_KEY)));
    }

    @Test
    void unknownTickerIsATypedNotFoundFailure() {
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments")).willReturn(
                aResponse().withStatus(404)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("""
                                {"type":"about:blank","title":"Not Found","status":404,
                                 "detail":"Unknown ticker: NOPE","code":"UNKNOWN_TICKER"}
                                """)));

        assertThatThrownBy(() -> client().listInstruments(deadline()))
                .isInstanceOfSatisfying(ExchangeApiException.NotFound.class,
                        e -> assertThat(e.code()).isEqualTo("UNKNOWN_TICKER"));
    }

    @Test
    void rejectedOrderIsATypedUnprocessableFailure() {
        EXCHANGE.stubFor(post(urlEqualTo("/api/orders")).willReturn(
                aResponse().withStatus(422)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("""
                                {"type":"about:blank","title":"Unprocessable Entity","status":422,
                                 "detail":"Idempotency key reused with a different body",
                                 "code":"IDEMPOTENCY_KEY_REUSED"}
                                """)));

        assertThatThrownBy(() -> client().placeOrder(
                PlaceOrderRequest.limit("STONKS", Side.SELL, 10, 121), "reused-key", deadline()))
                .isInstanceOfSatisfying(ExchangeApiException.Unprocessable.class,
                        e -> assertThat(e.code()).isEqualTo("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void generateIdempotencyKeyWhenCallerOmitsIt() {
        EXCHANGE.stubFor(post(urlEqualTo("/api/orders")).willReturn(
                aResponse().withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody(ORDER_JSON)));

        client().placeOrder(PlaceOrderRequest.limit("STONKS", Side.BUY, 10, 120), null, deadline());

        EXCHANGE.verify(postRequestedFor(urlEqualTo("/api/orders"))
                .withHeader("Idempotency-Key", matching("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")));
    }

    @Test
    void listOpenOrdersSweepsBothRestingStatusesAndEveryPage() {
        EXCHANGE.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .withQueryParam("page", equalTo("0"))
                .willReturn(okJson(orders(100))));
        EXCHANGE.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .withQueryParam("page", equalTo("1"))
                .willReturn(okJson(orders(2))));
        EXCHANGE.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED"))
                .willReturn(okJson("[]")));

        List<Order> orders = client().listOpenOrders(deadline());

        // A single clamped page would see 100 of 102 orders and re-place the invisible ones.
        assertThat(orders).hasSize(102);
        EXCHANGE.verify(getRequestedFor(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .withQueryParam("size", equalTo("100"))
                .withQueryParam("page", equalTo("1")));
        EXCHANGE.verify(1, getRequestedFor(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED")));
    }

    @Test
    void unauthorizedIsTypedAndCarriesExchangeCode() {
        EXCHANGE.stubFor(get(urlEqualTo("/api/instruments")).willReturn(
                aResponse().withStatus(401)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("{\"status\":401,\"code\":\"UNAUTHORIZED\",\"detail\":\"bad key\"}")));

        assertThatThrownBy(() -> client().listInstruments(deadline()))
                .isInstanceOfSatisfying(ExchangeApiException.Unauthorized.class,
                        e -> assertThat(e.code()).isEqualTo("UNAUTHORIZED"));
    }

    @Test
    void listOpenOrdersDoesNotStopAfterTwentyPages() {
        String fullPage = orders(100);
        for (int page = 0; page <= 20; page++) {
            EXCHANGE.stubFor(get(urlPathEqualTo("/api/orders"))
                    .withQueryParam("status", equalTo("OPEN"))
                    .withQueryParam("page", equalTo(String.valueOf(page)))
                    .willReturn(okJson(fullPage)));
        }
        EXCHANGE.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .withQueryParam("page", equalTo("21"))
                .willReturn(okJson(orders(2))));
        EXCHANGE.stubFor(get(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("PARTIALLY_FILLED"))
                .willReturn(okJson("[]")));

        List<Order> orders = client().listOpenOrders(deadline());

        assertThat(orders).hasSize(2102);
        EXCHANGE.verify(getRequestedFor(urlPathEqualTo("/api/orders"))
                .withQueryParam("status", equalTo("OPEN"))
                .withQueryParam("page", equalTo("20")));
    }

    @Test
    void circuitBreakerCountsConsecutiveLogicalFailuresAndSuccessResetsThem() {
        String scenario = "consecutive-failures";
        String state = Scenario.STARTED;
        int sequence = 0;
        for (int failingCall = 0; failingCall < 4; failingCall++) {
            for (int attempt = 0; attempt < 2; attempt++) {
                String next = "state-" + (++sequence);
                EXCHANGE.stubFor(get(urlPathEqualTo("/api/instruments"))
                        .inScenario(scenario)
                        .whenScenarioStateIs(state)
                        .willReturn(aResponse().withStatus(503))
                        .willSetStateTo(next));
                state = next;
            }
        }
        String recovered = "state-" + (++sequence);
        EXCHANGE.stubFor(get(urlPathEqualTo("/api/instruments"))
                .inScenario(scenario)
                .whenScenarioStateIs(state)
                .willReturn(okJson(INSTRUMENTS_JSON))
                .willSetStateTo(recovered));
        state = recovered;
        for (int failingCall = 0; failingCall < 4; failingCall++) {
            for (int attempt = 0; attempt < 2; attempt++) {
                String next = "state-" + (++sequence);
                EXCHANGE.stubFor(get(urlPathEqualTo("/api/instruments"))
                        .inScenario(scenario)
                        .whenScenarioStateIs(state)
                        .willReturn(aResponse().withStatus(503))
                        .willSetStateTo(next));
                state = next;
            }
        }
        EXCHANGE.stubFor(get(urlPathEqualTo("/api/instruments"))
                .inScenario(scenario)
                .whenScenarioStateIs(state)
                .willReturn(okJson(INSTRUMENTS_JSON)));

        ExchangeClient client = client();
        for (int failingCall = 0; failingCall < 4; failingCall++) {
            assertThatThrownBy(() -> client.listInstruments(deadline()))
                    .isInstanceOf(ExchangeApiException.Unavailable.class);
        }
        assertThat(client.listInstruments(deadline())).hasSize(1);
        for (int failingCall = 0; failingCall < 4; failingCall++) {
            assertThatThrownBy(() -> client.listInstruments(deadline()))
                    .isInstanceOf(ExchangeApiException.Unavailable.class);
        }
        assertThat(client.listInstruments(deadline())).hasSize(1);
    }

    @Test
    void rateLimitsDoNotCountAsCircuitBreakerFailures() {
        EXCHANGE.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(
                aResponse().withStatus(429).withHeader("Retry-After", "1")));
        FakeTimeSource time = new FakeTimeSource();
        MarketMakerProperties properties = properties(EXCHANGE.getRuntimeInfo().getHttpBaseUrl(), 30);
        ExchangeClient client = new ExchangeClient(
                properties,
                new HttpTransport(HttpClientConfig.newHttpClient(properties.connectTimeoutMs()),
                        HttpClientConfig.newJsonMapper()),
                new RequestPacer(properties.maxRequestsPerSecond(), time),
                time);

        for (int call = 0; call < 6; call++) {
            assertThatThrownBy(() -> client.listInstruments(Deadline.after(Duration.ofSeconds(10), time)))
                    .isInstanceOf(ExchangeApiException.RateLimited.class);
            time.advance(Duration.ofSeconds(2));
        }
        EXCHANGE.verify(6, getRequestedFor(urlEqualTo("/api/instruments")));
    }

    @Test
    void businessRejectionsDoNotCountAsCircuitBreakerFailures() {
        EXCHANGE.stubFor(get(urlPathEqualTo("/api/instruments")).willReturn(
                aResponse().withStatus(422)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("""
                                {"type":"about:blank","title":"Unprocessable Entity","status":422,
                                 "detail":"no funds","code":"INSUFFICIENT_FUNDS"}
                                """)));
        ExchangeClient client = client();

        for (int call = 0; call < 6; call++) {
            assertThatThrownBy(() -> client.listInstruments(deadline()))
                    .isInstanceOf(ExchangeApiException.Unprocessable.class);
        }
        EXCHANGE.verify(6, getRequestedFor(urlEqualTo("/api/instruments")));
    }

    @Test
    void batchPlaceSendsAllOrdersInOneRequestAndPreservesItemErrors() {
        EXCHANGE.stubFor(post(urlEqualTo("/api/orders/batch")).willReturn(
                aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                [
                                  {"index":0,"success":true,"order":%s,"errorCode":null,"errorMessage":null},
                                  {"index":1,"success":false,"order":null,"errorCode":"INSUFFICIENT_FUNDS","errorMessage":"no funds"}
                                ]
                                """.formatted(ORDER_JSON))));

        List<ExchangeClient.BatchPlaceOutcome> outcomes = client().placeOrdersBatch(List.of(
                new ExchangeClient.BatchOrderCommand("k1", PlaceOrderRequest.limit("STONKS", Side.BUY, 10, 120)),
                new ExchangeClient.BatchOrderCommand("k2", PlaceOrderRequest.limit("STONKS", Side.BUY, 10, 121))),
                deadline());

        assertThat(outcomes).hasSize(2);
        assertThat(outcomes.get(0).success()).isTrue();
        assertThat(outcomes.get(0).order().orderId()).isEqualTo(ORDER_ID);
        assertThat(outcomes.get(1).success()).isFalse();
        assertThat(outcomes.get(1).errorCode()).isEqualTo("INSUFFICIENT_FUNDS");
        EXCHANGE.verify(postRequestedFor(urlEqualTo("/api/orders/batch"))
                .withHeader("X-API-Key", equalTo(API_KEY))
                .withRequestBody(matching("^\\{\\\"items\\\":\\[.*"))
                .withRequestBody(matching(".*\"idempotencyKey\":\"k1\".*"))
                .withRequestBody(matching(".*\"idempotencyKey\":\"k2\".*")));
    }

    @Test
    void batchCancelSendsAllOrderIdsInOneRequestAndReportsPerItemOutcome() {
        EXCHANGE.stubFor(post(urlEqualTo("/api/orders/cancel-batch")).willReturn(
                aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                [
                                  {"orderId":"%s","success":false,"order":null,"errorCode":"ORDER_NOT_FOUND","errorMessage":"gone"}
                                ]
                                """.formatted(ORDER_ID))));

        List<ExchangeClient.BatchCancelOutcome> outcomes =
                client().cancelOrdersBatch(List.of(ORDER_ID, "cccccccc-cccc-cccc-cccc-cccccccccccc"), deadline());

        assertThat(outcomes).hasSize(1);
        assertThat(outcomes.get(0).orderId().toString()).isEqualTo(ORDER_ID);
        assertThat(outcomes.get(0).success()).isFalse();
        assertThat(outcomes.get(0).errorCode()).isEqualTo("ORDER_NOT_FOUND");
        EXCHANGE.verify(postRequestedFor(urlEqualTo("/api/orders/cancel-batch"))
                .withHeader("X-API-Key", equalTo(API_KEY))
                .withRequestBody(matching(".*\"orderIds\".*"))
                .withRequestBody(matching(".*" + ORDER_ID + ".*")));
    }

    private static String orders(int count) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("""
                    {"orderId":"order-%d","ticker":"STONKS","side":"BUY","type":"LIMIT",
                     "quantity":10,"priceMinor":119,"filledQuantity":0,"avgFillPriceMinor":null,
                     "status":"OPEN","createdAt":"2026-12-09T10:09:00Z",
                     "updatedAt":"2026-12-09T10:09:00Z"}""".formatted(i));
        }
        return json.append(']').toString();
    }
}
