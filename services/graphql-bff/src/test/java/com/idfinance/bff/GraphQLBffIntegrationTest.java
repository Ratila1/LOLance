package com.idfinance.bff;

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
import java.nio.charset.StandardCharsets;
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
class GraphQLBffIntegrationTest {

    private static final UUID MEME_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final List<CapturedRequest> REQUESTS = new CopyOnWriteArrayList<>();
    private static HttpServer server;
    private static int serverPort;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        startServer();
        registry.add("MEME_SERVICE_URL", () -> "http://127.0.0.1:" + serverPort);
        registry.add("EXCHANGE_SERVICE_URL", () -> "http://127.0.0.1:" + serverPort);
        registry.add("MARKET_DATA_SERVICE_URL", () -> "http://127.0.0.1:" + serverPort);
        registry.add("INTERNAL_TOKEN", () -> "configured-internal-token");
    }

    @BeforeEach
    void clearRequests() {
        REQUESTS.clear();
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
            server.createContext("/", GraphQLBffIntegrationTest::handle);
            server.setExecutor(Executors.newCachedThreadPool());
            server.start();
            serverPort = server.getAddress().getPort();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start mock meme service", ex);
        }
    }

    @Test
    void createAndArchiveMemeForwardAdminAndInternalTokens() throws Exception {
        Map<String, Object> createResponse = graphql(
                "mutation { createMeme(input: { ticker: \"STONKS\", title: \"Title\", "
                        + "imagePath: \"img/path\", contentType: \"image/png\", fileSizeBytes: 0 }) { id } }",
                Map.of("X-Admin-Token", "admin-token", "X-Internal-Token", "internal-token")
        );

        assertThat(errors(createResponse)).isEmpty();
        CapturedRequest createRequest = lastRequest();
        assertThat(createRequest.method()).isEqualTo("POST");
        assertThat(createRequest.path()).isEqualTo("/api/v1/memes");
        assertThat(createRequest.header("X-Admin-Token")).isEqualTo("admin-token");
        assertThat(createRequest.header("X-Internal-Token")).isEqualTo("internal-token");

        Map<String, Object> archiveResponse = graphql(
                "mutation { archiveMeme(id: \"" + MEME_ID + "\") }",
                Map.of("X-Admin-Token", "admin-token", "X-Internal-Token", "internal-token")
        );

        assertThat(errors(archiveResponse)).isEmpty();
        CapturedRequest archiveRequest = lastRequest();
        assertThat(archiveRequest.method()).isEqualTo("DELETE");
        assertThat(archiveRequest.path()).isEqualTo("/api/v1/memes/" + MEME_ID);
        assertThat(archiveRequest.header("X-Admin-Token")).isEqualTo("admin-token");
        assertThat(archiveRequest.header("X-Internal-Token")).isEqualTo("internal-token");
    }

    @Test
    void createMemeForwardsClientAuthorizationWithoutConfiguredTokenSubstitution() throws Exception {
        Map<String, Object> createResponse = graphql(
                "mutation { createMeme(input: { ticker: \"STONKS\", title: \"Title\", "
                        + "imagePath: \"img/path\", contentType: \"image/png\", fileSizeBytes: 0 }) { id } }",
                Map.of("Authorization", "Bearer user-jwt-token", "X-API-Key", "user-api-key")
        );

        assertThat(errors(createResponse)).isEmpty();
        CapturedRequest createRequest = lastRequest();
        assertThat(createRequest.method()).isEqualTo("POST");
        assertThat(createRequest.path()).isEqualTo("/api/v1/memes");
        assertThat(createRequest.header("X-Internal-Token")).isNull();
        assertThat(createRequest.header("Authorization")).isEqualTo("Bearer user-jwt-token");
        assertThat(createRequest.header("X-API-Key")).isEqualTo("user-api-key");
    }

    @Test
    void reactionMutationsForwardInternalToken() throws Exception {
        Map<String, Object> recordResponse = graphql(
                "mutation { recordMemeReactions(id: \"" + MEME_ID + "\", "
                        + "input: { views: 10, likes: 2, reposts: 1 }) { memeId viewsCount } }",
                Map.of("X-Internal-Token", "internal-token")
        );

        assertThat(errors(recordResponse)).isEmpty();
        CapturedRequest recordRequest = lastRequest();
        assertThat(recordRequest.method()).isEqualTo("POST");
        assertThat(recordRequest.path()).isEqualTo("/api/v1/memes/" + MEME_ID + "/reactions");
        assertThat(recordRequest.header("X-Internal-Token")).isEqualTo("internal-token");

        Map<String, Object> publishResponse = graphql(
                "mutation { publishMemeReaction(idOrTicker: \"STONKS\", "
                        + "input: { type: LIKE, count: 5, source: \"web\" }) }",
                Map.of("X-Internal-Token", "internal-token")
        );

        assertThat(errors(publishResponse)).isEmpty();
        CapturedRequest publishRequest = lastRequest();
        assertThat(publishRequest.method()).isEqualTo("POST");
        assertThat(publishRequest.path()).isEqualTo("/api/memes/STONKS/reactions");
        assertThat(publishRequest.header("X-Internal-Token")).isEqualTo("internal-token");
    }

    @Test
    void adminMutationsRequireAdminTokenAndForwardValidToken() throws Exception {
        Map<String, Object> missingResponse = graphql("mutation { syncNews }", Map.of());

        List<Map<String, Object>> missingErrors = errors(missingResponse);
        assertThat(missingErrors).hasSize(1);
        assertThat(missingErrors.getFirst().get("message")).isEqualTo("Admin token is required");
        assertThat(extensions(missingErrors.getFirst())).containsEntry("httpStatus", 401);
        assertThat(REQUESTS).isEmpty();

        Map<String, Object> validResponse = graphql(
                "mutation { syncNews }", Map.of("X-Admin-Token", "admin-token"));

        assertThat(errors(validResponse)).isEmpty();
        assertThat(data(validResponse)).containsEntry("syncNews", 7);
        CapturedRequest syncNewsRequest = lastRequest();
        assertThat(syncNewsRequest.path()).isEqualTo("/admin/sync/news");
        assertThat(syncNewsRequest.header("X-Admin-Token")).isEqualTo("admin-token");

        Map<String, Object> invalidResponse = graphql(
                "mutation { syncNews }", Map.of("X-Admin-Token", "bad-token"));

        List<Map<String, Object>> invalidErrors = errors(invalidResponse);
        assertThat(invalidErrors).hasSize(1);
        assertThat(invalidErrors.getFirst().get("message")).isEqualTo("Invalid admin token");
        assertThat(extensions(invalidErrors.getFirst())).containsEntry("httpStatus", 401);

        Map<String, Object> syncStarterResponse = graphql(
                "mutation { syncStarterMemes }", Map.of("X-Admin-Token", "admin-token"));

        assertThat(errors(syncStarterResponse)).isEmpty();
        assertThat(data(syncStarterResponse)).containsEntry("syncStarterMemes", 3);
        assertThat(lastRequest().path()).isEqualTo("/admin/sync/starter");

        Map<String, Object> delistResponse = graphql(
                "mutation { delistMeme(idOrTicker: \"STONKS\") }",
                Map.of("X-Admin-Token", "admin-token"));

        assertThat(errors(delistResponse)).isEmpty();
        assertThat(lastRequest().path()).isEqualTo("/admin/memes/STONKS/delist");
        assertThat(lastRequest().header("X-Admin-Token")).isEqualTo("admin-token");
    }

    @Test
    void malformedUuidArgumentReturnsValidationError() throws Exception {
        Map<String, Object> response = graphql(
                "mutation { archiveMeme(id: \"not-a-uuid\") }", Map.of());

        List<Map<String, Object>> errors = errors(response);
        assertThat(errors).hasSize(1);
        assertThat(errors.getFirst().get("message").toString()).contains("Invalid value for argument");
        assertThat(extensions(errors.getFirst())).containsEntry("classification", "ValidationError");
        assertThat(REQUESTS).isEmpty();
    }

    @Test
    void explicitNullInputsAndDefaultedArgumentsAreRejected() throws Exception {
        Map<String, Object> nullInputResponse = graphql(
                "mutation { recordMemeReactions(id: \"" + MEME_ID + "\", "
                        + "input: { views: null, likes: 1, reposts: 1 }) { memeId } }",
                Map.of());

        assertThat(errors(nullInputResponse)).isNotEmpty();
        assertThat(REQUESTS).isEmpty();

        Map<String, Object> nullArgResponse = graphql(
                "query { memes(page: null) { totalElements } }", Map.of());

        assertThat(errors(nullArgResponse)).isNotEmpty();
        assertThat(REQUESTS).isEmpty();
    }

    @Test
    void defaultArgumentsApplyAndBlockingClientCallSucceeds() throws Exception {
        Map<String, Object> response = graphql(
                "query { memes { totalElements size } }", Map.of());

        assertThat(errors(response)).isEmpty();
        Map<String, Object> memes = dataNode(response, "memes");
        assertThat(memes).containsEntry("totalElements", 0);
        CapturedRequest request = lastRequest();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/api/v1/memes");
        assertThat(request.query()).contains("page=0").contains("size=20");
    }

    @Test
    void instrumentsPagePassesOneBasedPageAndReturnsTotals() throws Exception {
        Map<String, Object> response = graphql(
                "query { instrumentsPage(page: 1, size: 2) { page size totalElements totalPages items { ticker status lastPriceMinor totalShares listedAt } } }",
                Map.of()
        );

        assertThat(errors(response)).isEmpty();
        Map<String, Object> page = dataNode(response, "instrumentsPage");
        assertThat(((Number) page.get("page")).intValue()).isEqualTo(1);
        assertThat(((Number) page.get("size")).intValue()).isEqualTo(2);
        assertThat(((Number) page.get("totalElements")).longValue()).isEqualTo(3);
        assertThat(((Number) page.get("totalPages")).intValue()).isEqualTo(2);
        List<Map<String, Object>> items = (List<Map<String, Object>>) page.get("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).get("ticker")).isEqualTo("AAA");
        assertThat(items.get(1).get("ticker")).isEqualTo("BBB");

        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/instruments/page");
        assertThat(request.query()).contains("page=0").contains("size=2");
    }

    @Test
    void validationErrorsFromServiceAreMappedToValidationError() throws Exception {
        Map<String, Object> response = graphql(
                "query { searchMemes(from: \"not-a-date\") { totalElements } }", Map.of());

        List<Map<String, Object>> errors = errors(response);
        assertThat(errors).hasSize(1);
        assertThat(errors.getFirst().get("message").toString()).contains("from");
        assertThat(extensions(errors.getFirst())).containsEntry("classification", "ValidationError");
        assertThat(REQUESTS).isEmpty();
    }

    @Test
    void marketOverviewBatchesMemeAndQuoteLookups() throws Exception {
        REQUESTS.clear();
        Map<String, Object> response = graphql("""
                query {
                  instruments {
                    ticker
                    meme { title imageUrl }
                    marketQuote { ticker lastPriceMinor change24hPct fairPriceMinor hasTrades }
                  }
                }
                """, Map.of());

        assertThat(errors(response)).isEmpty();
        List<Map<String, Object>> instruments = listNode(data(response), "instruments");
        assertThat(instruments).hasSize(2);
        Map<String, Object> first = instruments.getFirst();
        assertThat(first).containsEntry("ticker", "AAA");
        Map<String, Object> meme = nodeMap(first, "meme");
        assertThat(meme).containsEntry("title", "Alpha");
        Map<String, Object> quote = nodeMap(first, "marketQuote");
        assertThat(quote).containsEntry("ticker", "AAA");
        assertThat(((Number) quote.get("change24hPct")).doubleValue()).isEqualTo(3.0);
        assertThat(((Number) quote.get("fairPriceMinor")).longValue()).isEqualTo(105L);
        assertThat(quote).containsEntry("hasTrades", true);

        assertThat(countRequests("/api/instruments")).isEqualTo(1);
        assertThat(countRequests("/api/memes/batch")).isEqualTo(1);
        assertThat(countRequests("/api/quotes")).isEqualTo(1);
    }

    @Test
    void portfolioEnrichesPositionsWithBatchedCalls() throws Exception {
        REQUESTS.clear();
        Map<String, Object> response = graphql("""
                query {
                  portfolio {
                    playerId
                    positions {
                      ticker
                      meme { title }
                      marketQuote { lastPriceMinor }
                      hype { index }
                    }
                  }
                }
                """, Map.of());

        assertThat(errors(response)).isEmpty();
        Map<String, Object> portfolio = dataNode(response, "portfolio");
        assertThat(portfolio).containsEntry("playerId", "33333333-3333-3333-3333-333333333333");
        List<Map<String, Object>> positions = listNode(portfolio, "positions");
        assertThat(positions).hasSize(2);
        assertThat(nodeMap(positions.getFirst(), "meme")).containsEntry("title", "Alpha");
        assertThat(nodeMap(positions.getFirst(), "marketQuote")).containsEntry("lastPriceMinor", 100);
        assertThat(((Number) nodeMap(positions.getFirst(), "hype").get("index")).doubleValue()).isEqualTo(10.0);

        assertThat(countRequests("/api/portfolio")).isEqualTo(1);
        assertThat(countRequests("/api/memes/batch")).isEqualTo(1);
        assertThat(countRequests("/api/quotes")).isEqualTo(1);
        assertThat(countRequests("/api/hype")).isEqualTo(1);
    }

    @Test
    void accountSummaryReturnsPortfolioOrdersAndTrades() throws Exception {
        REQUESTS.clear();
        Map<String, Object> response = graphql("""
                query {
                  accountSummary(ordersStatus: ALL, ordersSize: 100, tradesSize: 50) {
                    portfolio { playerId }
                    orders { orderId }
                    trades { tradeId }
                  }
                }
                """, Map.of());

        assertThat(errors(response)).isEmpty();
        Map<String, Object> summary = dataNode(response, "accountSummary");
        assertThat(nodeMap(summary, "portfolio")).containsEntry("playerId", "33333333-3333-3333-3333-333333333333");
        assertThat(listNode(summary, "orders")).hasSize(1);
        assertThat(listNode(summary, "trades")).hasSize(1);
        assertThat(countRequests("/api/portfolio")).isEqualTo(1);
        assertThat(countRequests("/api/orders")).isEqualTo(1);
        assertThat(countRequests("/api/trades")).isEqualTo(1);
    }

    @Test
    void marketSeriesBatchFallsBackToIndicativeSeries() throws Exception {
        REQUESTS.clear();
        Map<String, Object> response = graphql("""
                query {
                  marketSeriesBatch(tickers: ["AAA", "BBB"], interval: "1m", limit: 10) {
                    ticker
                    interval
                    indicative
                    candles { ticker close }
                  }
                }
                """, Map.of());

        assertThat(errors(response)).isEmpty();
        List<Map<String, Object>> series = listNode(data(response), "marketSeriesBatch");
        assertThat(series).hasSize(2);
        assertThat(series.getFirst()).containsEntry("ticker", "AAA").containsEntry("indicative", false);
        assertThat(listNode(series.getFirst(), "candles")).hasSize(1);
        assertThat(series.get(1)).containsEntry("ticker", "BBB").containsEntry("indicative", true);
        assertThat(listNode(series.get(1), "candles").getFirst()).containsEntry("close", 205);

        assertThat(countRequests("/api/candles/AAA")).isEqualTo(1);
        assertThat(countRequests("/api/candles/BBB")).isEqualTo(1);
        assertThat(countRequests("/api/quotes/BBB/series")).isEqualTo(1);
        assertThat(countRequests("/api/quotes/AAA/series")).isZero();
    }

    @Test
    void tickerLiveReturnsOrderBookAndTrades() throws Exception {
        REQUESTS.clear();
        Map<String, Object> response = graphql("""
                query {
                  tickerLive(ticker: "AAA", depth: 3, tradeSize: 5) {
                    ticker
                    orderBook { ticker bids { priceMinor quantity } }
                    trades { tradeId priceMinor }
                  }
                }
                """, Map.of());

        assertThat(errors(response)).isEmpty();
        Map<String, Object> live = dataNode(response, "tickerLive");
        assertThat(live).containsEntry("ticker", "AAA");
        Map<String, Object> orderBook = nodeMap(live, "orderBook");
        assertThat(orderBook).containsEntry("ticker", "AAA");
        assertThat(listNode(orderBook, "bids")).hasSize(1);
        assertThat(listNode(live, "trades")).hasSize(1);
        assertThat(countRequests("/api/orderbook/AAA")).isEqualTo(1);
        assertThat(countRequests("/api/trades")).isEqualTo(1);
    }

    @Test
    void reactionMutationsForwardClientAuthWithoutTokenSubstitution() throws Exception {
        Map<String, Object> response = graphql(
                "mutation { recordMemeReactions(id: \"" + MEME_ID + "\", "
                        + "input: { views: 10, likes: 2, reposts: 1 }) { memeId viewsCount } }",
                Map.of("Authorization", "Bearer user-jwt-token", "X-API-Key", "user-api-key")
        );

        assertThat(errors(response)).isEmpty();
        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/v1/memes/" + MEME_ID + "/reactions");
        assertThat(request.header("Authorization")).isEqualTo("Bearer user-jwt-token");
        assertThat(request.header("X-API-Key")).isEqualTo("user-api-key");
        assertThat(request.header("X-Internal-Token")).isNull();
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
    private Map<String, Object> extensions(Map<String, Object> error) {
        Object extensions = error.get("extensions");
        return extensions == null ? Map.of() : (Map<String, Object>) extensions;
    }

    private CapturedRequest lastRequest() {
        assertThat(REQUESTS).isNotEmpty();
        return REQUESTS.getLast();
    }

    private static long countRequests(String path) {
        return REQUESTS.stream().filter(request -> path.equals(request.path())).count();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> nodeMap(Map<String, Object> node, String field) {
        Object value = node.get(field);
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : Map.of();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> listNode(Map<String, Object> node, String field) {
        Object value = node.get(field);
        return value instanceof List<?> ? (List<Map<String, Object>>) value : List.of();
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
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        REQUESTS.add(new CapturedRequest(method, path, query, headers, body));

        if ("DELETE".equals(method) && path.startsWith("/api/v1/memes/")) {
            respond(exchange, 204, null);
            return;
        }
        if ("POST".equals(method) && path.equals("/api/v1/memes")) {
            respond(exchange, 200, """
                    {"id":"%s","ticker":"STONKS","title":"Title","imageUrl":"img/path",
                     "contentType":"image/png","fileSizeBytes":0,"source":"MANUAL",
                     "viralityScore":0.0,"trendPhase":"RISING","status":"ACTIVE",
                     "viewsCount":0,"likesCount":0,"repostsCount":0,"commentsCount":0,
                     "forecastScore":0.0,"forecastDirection":"STABLE","tags":[],
                     "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}
                    """.formatted(MEME_ID));
            return;
        }
        if ("POST".equals(method) && path.startsWith("/api/v1/memes/") && path.endsWith("/reactions")) {
            respond(exchange, 200, analyticsJson());
            return;
        }
        if ("POST".equals(method) && path.startsWith("/api/memes/") && path.endsWith("/reactions")) {
            respond(exchange, 202, null);
            return;
        }
        if ("POST".equals(method) && path.equals("/admin/sync/starter")) {
            respond(exchange, 200, "{\"imported\":3}");
            return;
        }
        if ("POST".equals(method) && path.startsWith("/admin/memes/") && path.endsWith("/delist")) {
            respond(exchange, 204, null);
            return;
        }
        if ("POST".equals(method) && path.equals("/admin/sync/news")) {
            if ("bad-token".equals(headers.get("X-Admin-Token"))) {
                respond(exchange, 401,
                        "{\"title\":\"Invalid admin token\",\"status\":401,\"code\":\"UNAUTHORIZED\"}");
            } else {
                respond(exchange, 200, "{\"synced\":7}");
            }
            return;
        }
        if ("GET".equals(method) && path.equals("/api/instruments/page")) {
            respond(exchange, 200, """
                    {"items":[
                      {"ticker":"AAA","memeId":"11111111-1111-1111-1111-111111111111","status":"TRADING","lastPriceMinor":100,"totalShares":1000,"listedAt":"2026-01-01T00:00:00Z"},
                      {"ticker":"BBB","memeId":"22222222-2222-2222-2222-222222222222","status":"TRADING","lastPriceMinor":200,"totalShares":2000,"listedAt":"2026-01-02T00:00:00Z"}
                    ],"page":0,"size":2,"totalElements":3,"totalPages":2}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/v1/memes")) {
            respond(exchange, 200,
                    """
                    {"content":[],"totalElements":0,"totalPages":0,"number":0,"size":20}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/news")) {
            respond(exchange, 200,
                    """
                    {"content":[],"totalElements":0,"totalPages":0,"number":0,"size":20}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/memes/batch")) {
            respond(exchange, 200, memesBatchJson(query));
            return;
        }
        if ("GET".equals(method) && path.equals("/api/instruments")) {
            respond(exchange, 200, """
                    [
                      {"ticker":"AAA","memeId":"11111111-1111-1111-1111-111111111111",
                       "status":"TRADING","lastPriceMinor":100,"totalShares":1000,"listedAt":"2026-01-01T00:00:00Z"},
                      {"ticker":"BBB","memeId":"22222222-2222-2222-2222-222222222222",
                       "status":"TRADING","lastPriceMinor":200,"totalShares":2000,"listedAt":"2026-01-02T00:00:00Z"}
                    ]
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/quotes")) {
            respond(exchange, 200, """
                    [
                      {"ticker":"AAA","lastPriceMinor":100,"change1mPct":1.0,"change15mPct":2.0,
                       "change24hPct":3.0,"volume15m":50,"asOf":"2026-01-01T00:00:00Z",
                       "fairPriceMinor":105,"fairChange1mPct":0.5,"fairChange15mPct":1.5,
                       "fairChange24hPct":2.5,"hasTrades":true,"initialPriceMinor":90},
                      {"ticker":"BBB","lastPriceMinor":200,"change1mPct":-1.0,"change15mPct":-2.0,
                       "change24hPct":-3.0,"volume15m":70,"asOf":"2026-01-01T00:00:00Z",
                       "fairPriceMinor":195,"fairChange1mPct":-0.5,"fairChange15mPct":-1.5,
                       "fairChange24hPct":-2.5,"hasTrades":false,"initialPriceMinor":210}
                    ]
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/portfolio")) {
            respond(exchange, 200, """
                    {"playerId":"33333333-3333-3333-3333-333333333333","displayName":"Alice",
                     "balanceMinor":500000,"reservedMinor":1000,"positions":[
                       {"ticker":"AAA","quantity":10,"reservedQuantity":1,"avgPriceMinor":95},
                       {"ticker":"BBB","quantity":5,"reservedQuantity":0,"avgPriceMinor":180}
                     ]}
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/orders")) {
            respond(exchange, 200, """
                    [{"orderId":"44444444-4444-4444-4444-444444444444","ticker":"AAA",
                      "side":"BUY","type":"LIMIT","quantity":10,"priceMinor":95,
                      "filledQuantity":10,"avgFillPriceMinor":95,"status":"FILLED",
                      "statusReason":null,"createdAt":"2026-01-01T00:00:00Z",
                      "updatedAt":"2026-01-01T00:00:00Z"}]
                    """);
            return;
        }
        if ("GET".equals(method) && path.equals("/api/trades")) {
            respond(exchange, 200, """
                    [{"tradeId":"55555555-5555-5555-5555-555555555555","ticker":"AAA",
                      "sequence":1,"priceMinor":100,"quantity":10,
                      "buyerId":"33333333-3333-3333-3333-333333333333",
                      "sellerId":"66666666-6666-6666-6666-666666666666",
                      "kind":"MATCH","executedAt":"2026-01-01T00:00:00Z"}]
                    """);
            return;
        }
        if ("GET".equals(method) && path.startsWith("/api/candles/")) {
            String ticker = path.substring("/api/candles/".length());
            if ("AAA".equals(ticker)) {
                respond(exchange, 200, """
                        [{"ticker":"AAA","interval":"1m","openTime":"2026-01-01T00:00:00Z",
                          "open":100,"high":110,"low":90,"close":105,"volume":50,"trades":5}]
                        """);
            } else {
                respond(exchange, 200, "[]");
            }
            return;
        }
        if ("GET".equals(method) && path.matches("/api/quotes/[^/]+/series")) {
            String ticker = path.substring("/api/quotes/".length(), path.length() - "/series".length());
            respond(exchange, 200, """
                    [{"ticker":"%s","interval":"1m","openTime":"2026-01-01T00:00:00Z",
                      "open":200,"high":210,"low":190,"close":205,"volume":0,"trades":0}]
                    """.formatted(ticker));
            return;
        }
        if ("GET".equals(method) && path.equals("/api/hype")) {
            respond(exchange, 200, """
                    {"items":[
                      {"ticker":"AAA","window":"15m","index":10.0,"eventsCount":2,
                       "ratePerMin":0.5,"velocity":1.0,"trend":"RISING",
                       "totals":{"views":10,"likes":2,"reposts":1},"computedAt":"2026-01-01T00:00:00Z"},
                      {"ticker":"BBB","window":"15m","index":20.0,"eventsCount":3,
                       "ratePerMin":1.0,"velocity":2.0,"trend":"VIRAL",
                       "totals":{"views":20,"likes":4,"reposts":2},"computedAt":"2026-01-01T00:00:00Z"}
                    ]}
                    """);
            return;
        }
        if ("GET".equals(method) && path.startsWith("/api/orderbook/")) {
            respond(exchange, 200, """
                    {"ticker":"AAA","lastPriceMinor":100,
                     "bids":[{"priceMinor":99,"quantity":5}],
                     "asks":[{"priceMinor":101,"quantity":4}],
                     "asOf":"2026-01-01T00:00:00Z"}
                    """);
            return;
        }
        respond(exchange, 404,
                "{\"title\":\"Not found\",\"status\":404,\"detail\":\"Unhandled mock route " + method + " " + path + "\"}");
    }

    private static String memesBatchJson(String query) {
        String tickers = query == null ? "" : query.replace("tickers=", "");
        StringBuilder result = new StringBuilder("[");
        if (tickers.contains("AAA")) {
            result.append("""
                    {"id":"11111111-1111-1111-1111-111111111111","ticker":"AAA","title":"Alpha",
                     "description":"A","imageUrl":"/api/v1/memes/11111111-1111-1111-1111-111111111111/image",
                     "contentType":"image/png","fileSizeBytes":10,"source":"MANUAL","sourceChannel":"x",
                     "viralityScore":10.0,"trendPhase":"RISING","status":"ACTIVE","viewsCount":1,
                     "likesCount":2,"repostsCount":3,"commentsCount":4,"forecastScore":5.0,
                     "forecastDirection":"UP","tags":["tag"],"createdAt":"2026-01-01T00:00:00Z",
                     "updatedAt":"2026-01-01T00:00:00Z"}
                    """);
        }
        if (tickers.contains("BBB")) {
            if (result.length() > 1) {
                result.append(',');
            }
            result.append("""
                    {"id":"22222222-2222-2222-2222-222222222222","ticker":"BBB","title":"Beta",
                     "description":"B","imageUrl":"/api/v1/memes/22222222-2222-2222-2222-222222222222/image",
                     "contentType":"image/png","fileSizeBytes":20,"source":"MANUAL","sourceChannel":"y",
                     "viralityScore":20.0,"trendPhase":"PEAK","status":"ACTIVE","viewsCount":2,
                     "likesCount":3,"repostsCount":4,"commentsCount":5,"forecastScore":6.0,
                     "forecastDirection":"UP","tags":["tag2"],"createdAt":"2026-01-01T00:00:00Z",
                     "updatedAt":"2026-01-01T00:00:00Z"}
                    """);
        }
        result.append(']');
        return result.toString();
    }

    private static String analyticsJson() {
        return """
                {"memeId":"%s","ticker":"STONKS","viewsCount":10,"likesCount":2,
                 "repostsCount":1,"commentsCount":0,"viralityScore":12.0,"trendPhase":"RISING",
                 "forecastScore":20.0,"forecastDirection":"UP","history":[]}
                """.formatted(MEME_ID);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        if (body == null) {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
            return;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private record CapturedRequest(
            String method,
            String path,
            String query,
            Map<String, String> headers,
            String body
    ) {
        String header(String name) {
            return headers.get(name);
        }
    }
}
