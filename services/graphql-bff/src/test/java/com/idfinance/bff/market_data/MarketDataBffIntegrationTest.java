package com.idfinance.bff.market_data;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MarketDataBffIntegrationTest {

    private static final UUID PLAYER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final List<CapturedRequest> REQUESTS = new CopyOnWriteArrayList<>();
    private static HttpServer server;
    private static int serverPort;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        startServer();
        registry.add("MARKET_DATA_SERVICE_URL", () -> "http://127.0.0.1:" + serverPort);
    }

    @BeforeEach
    void clearRequests() {
        REQUESTS.clear();
        circuitBreakerRegistry.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private static synchronized void startServer() {
        if (server != null) {
            return;
        }
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", MarketDataBffIntegrationTest::handle);
            server.setExecutor(Executors.newCachedThreadPool());
            server.start();
            serverPort = server.getAddress().getPort();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start mock market-data service", ex);
        }
    }

    @Test
    void marketQuotesForwardsApiKeyAndDecodesResponse() throws Exception {
        Map<String, Object> response = graphql(
                "query { marketQuotes { ticker lastPriceMinor change1mPct change15mPct volume15m asOf } }",
                Map.of("Authorization", "Bearer client-jwt", "X-API-Key", "client-key")
        );

        assertThat(errors(response)).isEmpty();
        List<Map<String, Object>> quotes = listNode(response, "marketQuotes");
        assertThat(quotes).hasSize(1);
        Map<String, Object> quote = quotes.getFirst();
        assertThat(quote).containsEntry("ticker", "PEPE");
        assertThat(((Number) quote.get("lastPriceMinor")).longValue()).isEqualTo(12345L);
        assertThat(((Number) quote.get("change1mPct")).doubleValue()).isEqualTo(1.5);
        assertThat(((Number) quote.get("change15mPct")).doubleValue()).isEqualTo(-2.25);
        assertThat(((Number) quote.get("volume15m")).longValue()).isEqualTo(1000L);
        assertThat(quote).containsEntry("asOf", "2026-01-01T00:00:00Z");

        CapturedRequest request = lastRequest();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/api/quotes");
        assertThat(request.query()).isNullOrEmpty();
        assertThat(request.header("Authorization")).isEqualTo("Bearer client-jwt");
        assertThat(request.header("X-API-Key")).isEqualTo("client-key");
    }

    @Test
    void marketCandlesAppliesDefaultsAndForwardsExplicitArguments() throws Exception {
        Map<String, Object> defaultResponse = graphql(
                "query { marketCandles(ticker: \"PEPE\") { ticker interval openTime open high low close volume trades } }",
                Map.of("X-API-Key", "client-key")
        );

        assertThat(errors(defaultResponse)).isEmpty();
        List<Map<String, Object>> candles = listNode(defaultResponse, "marketCandles");
        assertThat(candles).hasSize(1);
        Map<String, Object> candle = candles.getFirst();
        assertThat(candle).containsEntry("ticker", "PEPE");
        assertThat(candle).containsEntry("interval", "5m");
        assertThat(candle).containsEntry("openTime", "2026-01-01T00:00:00Z");
        assertThat(((Number) candle.get("open")).longValue()).isEqualTo(100L);
        assertThat(((Number) candle.get("high")).longValue()).isEqualTo(120L);
        assertThat(((Number) candle.get("low")).longValue()).isEqualTo(90L);
        assertThat(((Number) candle.get("close")).longValue()).isEqualTo(110L);
        assertThat(((Number) candle.get("volume")).longValue()).isEqualTo(50L);
        assertThat(((Number) candle.get("trades")).longValue()).isEqualTo(5L);

        CapturedRequest defaultRequest = lastRequest();
        assertThat(defaultRequest.path()).isEqualTo("/api/candles/PEPE");
        assertThat(defaultRequest.queryParams())
                .containsEntry("interval", "1m")
                .containsEntry("limit", "100")
                .doesNotContainKeys("from", "to");
        assertThat(defaultRequest.header("X-API-Key")).isEqualTo("client-key");

        REQUESTS.clear();
        Map<String, Object> explicitResponse = graphql(
                "query { marketCandles(ticker: \"PEPE\", interval: \"5m\", "
                        + "from: \"2026-01-01T00:00:00Z\", to: \"2026-01-01T01:00:00Z\", limit: 250) { ticker } }",
                Map.of()
        );

        assertThat(errors(explicitResponse)).isEmpty();
        CapturedRequest explicitRequest = lastRequest();
        assertThat(explicitRequest.path()).isEqualTo("/api/candles/PEPE");
        assertThat(explicitRequest.queryParams())
                .containsEntry("interval", "5m")
                .containsEntry("from", "2026-01-01T00:00:00Z")
                .containsEntry("to", "2026-01-01T01:00:00Z")
                .containsEntry("limit", "250");
        assertThat(explicitRequest.header("X-API-Key")).isNull();
    }

    @Test
    void marketHypeAppliesDefaultWindowAndForwardsOverrides() throws Exception {
        Map<String, Object> response = graphql(
                "query { marketHype(ticker: \"PEPE\") { ticker window index eventsCount ratePerMin "
                        + "velocity trend totals { views likes reposts } computedAt } }",
                Map.of("X-API-Key", "client-key")
        );

        assertThat(errors(response)).isEmpty();
        Map<String, Object> hype = dataNode(response, "marketHype");
        assertThat(hype).containsEntry("ticker", "PEPE");
        assertThat(hype).containsEntry("window", "15m");
        assertThat(((Number) hype.get("index")).doubleValue()).isEqualTo(10.5);
        assertThat(((Number) hype.get("eventsCount")).longValue()).isEqualTo(3L);
        assertThat(((Number) hype.get("ratePerMin")).doubleValue()).isEqualTo(1.25);
        assertThat(((Number) hype.get("velocity")).doubleValue()).isEqualTo(2.0);
        assertThat(hype).containsEntry("trend", "VIRAL");
        assertThat(hype).containsEntry("computedAt", "2026-01-01T00:00:00Z");
        @SuppressWarnings("unchecked")
        Map<String, Object> totals = (Map<String, Object>) hype.get("totals");
        assertThat(((Number) totals.get("views")).longValue()).isEqualTo(100L);
        assertThat(((Number) totals.get("likes")).longValue()).isEqualTo(20L);
        assertThat(((Number) totals.get("reposts")).longValue()).isEqualTo(5L);

        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/hype/PEPE");
        assertThat(request.queryParams()).containsEntry("window", "15m");
        assertThat(request.header("X-API-Key")).isEqualTo("client-key");

        REQUESTS.clear();
        Map<String, Object> customResponse = graphql(
                "query { marketHype(ticker: \"PEPE\", window: \"1h\") { ticker } }",
                Map.of()
        );

        assertThat(errors(customResponse)).isEmpty();
        assertThat(lastRequest().queryParams()).containsEntry("window", "1h");
    }

    @Test
    void marketHypeBatchTrimsDeduplicatesAndJoinsTickers() throws Exception {
        Map<String, Object> response = graphql(
                "query { marketHypeBatch(tickers: [\" PEPE \", \"DOGE\", \"PEPE\"], window: \"5m\") "
                        + "{ items { ticker window index trend totals { views likes reposts } computedAt } } }",
                Map.of("X-API-Key", "client-key")
        );

        assertThat(errors(response)).isEmpty();
        Map<String, Object> batch = dataNode(response, "marketHypeBatch");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) batch.get("items");
        assertThat(items).hasSize(2);
        assertThat(items.getFirst()).containsEntry("ticker", "PEPE");
        assertThat(items.get(1)).containsEntry("ticker", "DOGE");

        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/hype");
        assertThat(request.queryParams())
                .containsEntry("tickers", "PEPE,DOGE")
                .containsEntry("window", "5m");
        assertThat(request.header("X-API-Key")).isEqualTo("client-key");

        REQUESTS.clear();
        Map<String, Object> defaultWindowResponse = graphql(
                "query { marketHypeBatch(tickers: [\"PEPE\"]) { items { ticker } } }",
                Map.of()
        );

        assertThat(errors(defaultWindowResponse)).isEmpty();
        assertThat(lastRequest().queryParams())
                .containsEntry("tickers", "PEPE")
                .containsEntry("window", "15m");
    }

    @Test
    void marketHypeSeriesAppliesDefaultsAndForwardsExplicitStep() throws Exception {
        Map<String, Object> response = graphql(
                "query { marketHypeSeries(ticker: \"PEPE\") { ticker step points { t value } } }",
                Map.of("X-API-Key", "client-key")
        );

        assertThat(errors(response)).isEmpty();
        Map<String, Object> series = dataNode(response, "marketHypeSeries");
        assertThat(series).containsEntry("ticker", "PEPE");
        assertThat(series).containsEntry("step", "5m");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> points = (List<Map<String, Object>>) series.get("points");
        assertThat(points).hasSize(2);
        assertThat(points.getFirst()).containsEntry("t", "2026-01-01T00:00:00Z");
        assertThat(((Number) points.getFirst().get("value")).doubleValue()).isEqualTo(12.5);
        assertThat(((Number) points.get(1).get("value")).doubleValue()).isEqualTo(0.0);

        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/hype/PEPE/series");
        assertThat(request.queryParams())
                .containsEntry("window", "1h")
                .containsEntry("step", "1m");
        assertThat(request.header("X-API-Key")).isEqualTo("client-key");

        REQUESTS.clear();
        Map<String, Object> customResponse = graphql(
                "query { marketHypeSeries(ticker: \"PEPE\", window: \"1h\", step: \"5m\") { ticker } }",
                Map.of()
        );

        assertThat(errors(customResponse)).isEmpty();
        assertThat(lastRequest().queryParams())
                .containsEntry("window", "1h")
                .containsEntry("step", "5m");
    }

    @Test
    void marketTopMoversAppliesDefaultsAndForwardsCustomQuery() throws Exception {
        Map<String, Object> response = graphql(
                "query { marketTopMovers { window items { ticker changePct lastPriceMinor "
                        + "hypeIndex velocity trend } } }",
                Map.of("X-API-Key", "client-key")
        );

        assertThat(errors(response)).isEmpty();
        Map<String, Object> movers = dataNode(response, "marketTopMovers");
        assertThat(movers).containsEntry("window", "15m");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) movers.get("items");
        assertThat(items).hasSize(1);
        Map<String, Object> mover = items.getFirst();
        assertThat(mover).containsEntry("ticker", "PEPE");
        assertThat(((Number) mover.get("changePct")).doubleValue()).isEqualTo(5.0);
        assertThat(((Number) mover.get("lastPriceMinor")).longValue()).isEqualTo(12345L);
        assertThat(((Number) mover.get("hypeIndex")).doubleValue()).isEqualTo(10.5);
        assertThat(((Number) mover.get("velocity")).doubleValue()).isEqualTo(2.0);
        assertThat(mover).containsEntry("trend", "VIRAL");

        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/analytics/top-movers");
        assertThat(request.queryParams())
                .containsEntry("window", "15m")
                .containsEntry("by", "price")
                .containsEntry("limit", "10")
                .containsEntry("offset", "0");
        assertThat(request.header("X-API-Key")).isEqualTo("client-key");

        REQUESTS.clear();
        Map<String, Object> customResponse = graphql(
                "query { marketTopMovers(window: \"1h\", by: \"hype\", limit: 5, offset: 2) { window } }",
                Map.of()
        );

        assertThat(errors(customResponse)).isEmpty();
        assertThat(lastRequest().queryParams())
                .containsEntry("window", "1h")
                .containsEntry("by", "hype")
                .containsEntry("limit", "5")
                .containsEntry("offset", "2");
    }

    @Test
    void marketLeaderboardAppliesDefaultLimitAndDecodesEntries() throws Exception {
        Map<String, Object> response = graphql(
                "query { marketLeaderboard { asOf entries { rank playerId displayName "
                        + "portfolioValueMinor cashMinor positionsValueMinor } } }",
                Map.of("X-API-Key", "client-key")
        );

        assertThat(errors(response)).isEmpty();
        Map<String, Object> leaderboard = dataNode(response, "marketLeaderboard");
        assertThat(leaderboard).containsEntry("asOf", "2026-01-01T00:00:00Z");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) leaderboard.get("entries");
        assertThat(entries).hasSize(1);
        Map<String, Object> entry = entries.getFirst();
        assertThat(((Number) entry.get("rank")).intValue()).isEqualTo(1);
        assertThat(entry).containsEntry("playerId", PLAYER_ID.toString());
        assertThat(entry).containsEntry("displayName", "Alice");
        assertThat(((Number) entry.get("portfolioValueMinor")).longValue()).isEqualTo(1000000L);
        assertThat(((Number) entry.get("cashMinor")).longValue()).isEqualTo(500000L);
        assertThat(((Number) entry.get("positionsValueMinor")).longValue()).isEqualTo(500000L);

        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/leaderboard");
        assertThat(request.queryParams()).containsEntry("limit", "50");
        assertThat(request.header("X-API-Key")).isEqualTo("client-key");

        REQUESTS.clear();
        Map<String, Object> customResponse = graphql(
                "query { marketLeaderboard(limit: 2) { asOf } }",
                Map.of()
        );

        assertThat(errors(customResponse)).isEmpty();
        assertThat(lastRequest().queryParams()).containsEntry("limit", "2");
    }

    @Test
    void validationErrorsReturnValidationErrorAndNeverCallUpstream() throws Exception {
        assertValidationError("query { marketHype(ticker: \"bad!\") { ticker } }", "ticker");
        assertValidationError("query { marketHype(ticker: \"PEPE\", window: \"2s\") { ticker } }", "window");
        assertValidationError("query { marketCandles(ticker: \"PEPE\", interval: \"2m\") { ticker } }", "interval");
        assertValidationError("query { marketCandles(ticker: \"PEPE\", limit: 1001) { ticker } }", "limit");
        assertValidationError("query { marketCandles(ticker: \"PEPE\", from: \"not-a-date\") { ticker } }", "from");
        assertValidationError(
                "query { marketCandles(ticker: \"PEPE\", from: \"2026-01-02T00:00:00Z\", "
                        + "to: \"2026-01-01T00:00:00Z\") { ticker } }",
                "before");
        assertValidationError(
                "query { marketHypeSeries(ticker: \"PEPE\", window: \"15m\", step: \"1h\") { ticker } }",
                "step");
        assertValidationError("query { marketHypeBatch(tickers: []) { items { ticker } } }", "tickers");
        assertValidationError(
                "query { marketHypeBatch(tickers: [\"PEPE\", \" \"]) { items { ticker } } }",
                "ticker");
        assertValidationError("query { marketTopMovers(by: \"volume\") { window } }", "by");
        assertValidationError("query { marketTopMovers(limit: 101) { window } }", "limit");
        assertValidationError("query { marketTopMovers(offset: -1) { window } }", "offset");
        assertValidationError("query { marketLeaderboard(limit: 101) { asOf } }", "limit");

        assertThat(REQUESTS).isEmpty();
    }

    @Test
    void downstream5xxIsSanitizedAndRetriedOnlyForReadOperation() throws Exception {
        Map<String, Object> clientErrorResponse = graphql(
                "query { marketHype(ticker: \"FAIL\") { ticker } }",
                Map.of()
        );

        List<Map<String, Object>> clientErrors = errors(clientErrorResponse);
        assertThat(clientErrors).hasSize(1);
        assertThat(clientErrors.getFirst().get("message")).isEqualTo("Market data rejected ticker");
        Map<String, Object> clientExtensions = extensions(clientErrors.getFirst());
        assertThat(clientExtensions)
                .containsEntry("classification", "ValidationError")
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Invalid ticker")
                .containsEntry("status", 400)
                .containsEntry("detail", "Market data rejected ticker")
                .containsEntry("httpStatus", 400)
                .containsEntry("code", "INVALID_REQUEST")
                .containsEntry("traceId", "trace-400");
        assertThat(REQUESTS).hasSize(1);
        assertThat(REQUESTS.getFirst().path()).isEqualTo("/api/hype/FAIL");

        REQUESTS.clear();
        Map<String, Object> serverErrorResponse = graphql(
                "query { marketLeaderboard(limit: 99) { asOf } }",
                Map.of()
        );

        List<Map<String, Object>> serverErrors = errors(serverErrorResponse);
        assertThat(serverErrors).hasSize(1);
        assertThat(serverErrors.getFirst().get("message")).isEqualTo("Upstream service is unavailable");
        Map<String, Object> serverExtensions = extensions(serverErrors.getFirst());
        assertThat(serverExtensions)
                .containsEntry("title", "Service Unavailable")
                .containsEntry("status", 503)
                .containsEntry("detail", "Upstream service is unavailable")
                .containsEntry("httpStatus", 503)
                .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                .containsEntry("traceId", "trace-500")
                .doesNotContainValue("ClickHouse unavailable");
        assertThat(REQUESTS).hasSize(2);
        assertThat(REQUESTS).allSatisfy(request -> assertThat(request.path()).isEqualTo("/api/leaderboard"));
    }

    private void assertValidationError(String query, String expectedMessagePart) throws Exception {
        Map<String, Object> response = graphql(query, Map.of());
        List<Map<String, Object>> errors = errors(response);
        assertThat(errors).as("errors for %s", query).hasSize(1);
        assertThat(errors.getFirst().get("message").toString()).contains(expectedMessagePart);
        assertThat(extensions(errors.getFirst())).containsEntry("classification", "ValidationError");
    }

    private Map<String, Object> graphql(String query, Map<String, String> headers) throws Exception {
        var request = post("/graphql")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);
        headers.forEach(request::header);
        String content = objectMapper.writeValueAsString(Map.of("query", query));
        MvcResult result = mockMvc.perform(request.content(content))
                .andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mockMvc.perform(asyncDispatch(result))
                    .andExpect(status().isOk())
                    .andReturn();
        } else {
            assertThat(result.getResponse().getStatus()).isEqualTo(200);
        }
        Map<String, Object> body = objectMapper.readValue(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                new TypeReference<Map<String, Object>>() {
                }
        );
        assertThat(body).isNotNull();
        return body;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> errors(Map<String, Object> response) {
        Object errors = response.get("errors");
        return errors == null ? List.of() : (List<Map<String, Object>>) errors;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(Map<String, Object> response) {
        Object data = response.get("data");
        return data == null ? Map.of() : (Map<String, Object>) data;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> dataNode(Map<String, Object> response, String field) {
        Object node = data(response).get(field);
        return node == null ? Map.of() : (Map<String, Object>) node;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> listNode(Map<String, Object> response, String field) {
        Object node = data(response).get(field);
        return node == null ? List.of() : (List<Map<String, Object>>) node;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extensions(Map<String, Object> error) {
        Object extensions = error.get("extensions");
        return extensions == null ? Map.of() : (Map<String, Object>) extensions;
    }

    private CapturedRequest lastRequest() {
        assertThat(REQUESTS).isNotEmpty();
        return REQUESTS.getLast();
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getRawQuery();
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        exchange.getRequestHeaders().forEach((name, values) -> {
            if (values != null && !values.isEmpty()) {
                headers.put(name, values.getFirst());
            }
        });
        REQUESTS.add(new CapturedRequest(method, path, query, headers));

        if ("GET".equals(method) && path.equals("/api/hype/FAIL")) {
            respond(exchange, 400, """
                    {"title":"Invalid ticker","detail":"Market data rejected ticker",
                     "code":"INVALID_REQUEST","traceId":"trace-400","status":400}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/leaderboard")
                && query != null && query.contains("limit=99")) {
            respond(exchange, 500, """
                    {"title":"Internal market failure","detail":"ClickHouse unavailable",
                     "code":"SOURCE_UNAVAILABLE","traceId":"trace-500","status":500}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/quotes")) {
            respond(exchange, 200, """
                    [{"ticker":"PEPE","lastPriceMinor":12345,"change1mPct":1.5,
                      "change15mPct":-2.25,"volume15m":1000,"asOf":"2026-01-01T00:00:00Z"}]
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/candles/PEPE")) {
            respond(exchange, 200, """
                    [{"ticker":"PEPE","interval":"5m","openTime":"2026-01-01T00:00:00Z",
                      "open":100,"high":120,"low":90,"close":110,"volume":50,"trades":5}]
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/hype/PEPE/series")) {
            respond(exchange, 200, """
                    {"ticker":"PEPE","step":"5m","points":[
                      {"t":"2026-01-01T00:00:00Z","value":12.5},
                      {"t":"2026-01-01T00:05:00Z","value":0.0}
                    ]}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/hype/PEPE")) {
            respond(exchange, 200, """
                    {"ticker":"PEPE","window":"15m","index":10.5,"eventsCount":3,
                     "ratePerMin":1.25,"velocity":2.0,"trend":"VIRAL",
                     "totals":{"views":100,"likes":20,"reposts":5},
                     "computedAt":"2026-01-01T00:00:00Z"}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/hype")) {
            respond(exchange, 200, """
                    {"items":[
                      {"ticker":"PEPE","window":"15m","index":10.5,"eventsCount":3,
                       "ratePerMin":1.25,"velocity":2.0,"trend":"VIRAL",
                       "totals":{"views":100,"likes":20,"reposts":5},
                       "computedAt":"2026-01-01T00:00:00Z"},
                      {"ticker":"DOGE","window":"15m","index":0.0,"eventsCount":0,
                       "ratePerMin":0.0,"velocity":0.0,"trend":"FLAT",
                       "totals":{"views":0,"likes":0,"reposts":0},
                       "computedAt":"2026-01-01T00:00:00Z"}
                    ]}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/analytics/top-movers")) {
            respond(exchange, 200, """
                    {"window":"15m","items":[
                      {"ticker":"PEPE","changePct":5.0,"lastPriceMinor":12345,
                       "hypeIndex":10.5,"velocity":2.0,"trend":"VIRAL"}
                    ]}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/leaderboard")) {
            respond(exchange, 200, """
                    {"asOf":"2026-01-01T00:00:00Z","entries":[
                      {"rank":1,"playerId":"11111111-1111-1111-1111-111111111111",
                       "displayName":"Alice","portfolioValueMinor":1000000,
                       "cashMinor":500000,"positionsValueMinor":500000}
                    ]}
                    """);
            return;
        }
        respond(exchange, 404,
                "{\"title\":\"Not found\",\"status\":404,\"detail\":\"Unhandled mock route "
                        + method + " " + path + "\"}");
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> params = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int separator = pair.indexOf('=');
            String name = separator >= 0 ? pair.substring(0, separator) : pair;
            String value = separator >= 0 ? pair.substring(separator + 1) : "";
            params.put(
                    URLDecoder.decode(name, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return params;
    }

    private record CapturedRequest(
            String method,
            String path,
            String query,
            Map<String, String> headers
    ) {
        String header(String name) {
            return headers.get(name);
        }

        Map<String, String> queryParams() {
            return parseQuery(query);
        }
    }
}
