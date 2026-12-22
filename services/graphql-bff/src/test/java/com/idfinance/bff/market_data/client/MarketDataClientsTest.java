package com.idfinance.bff.market_data.client;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import com.idfinance.bff.core.util.ApiExceptionResolver;
import com.idfinance.bff.core.util.HttpClientBuilder;
import com.idfinance.bff.market_data.dto.candle.CandleDto;
import com.idfinance.bff.market_data.dto.hype.HypeBatchDto;
import com.idfinance.bff.market_data.dto.hype.HypeDto;
import com.idfinance.bff.market_data.dto.hype.HypePointDto;
import com.idfinance.bff.market_data.dto.hype.HypeSeriesDto;
import com.idfinance.bff.market_data.dto.leaderboard.LeaderboardDto;
import com.idfinance.bff.market_data.dto.leaderboard.LeaderboardEntryDto;
import com.idfinance.bff.market_data.dto.movers.MoverDto;
import com.idfinance.bff.market_data.dto.movers.MoversDto;
import com.idfinance.bff.market_data.dto.quote.MarketQuoteDto;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarketDataClientsTest {

    private static final List<CapturedRequest> REQUESTS = new CopyOnWriteArrayList<>();
    private static final UUID PLAYER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private HttpServer server;
    private MarketQuoteClient quoteClient;
    private CandleClient candleClient;
    private HypeClient hypeClient;
    private MoversClient moversClient;
    private LeaderboardClient leaderboardClient;

    @BeforeEach
    void setUp() throws IOException {
        REQUESTS.clear();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", MarketDataClientsTest::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        HttpClientBuilder builder = new HttpClientBuilder(new ApiExceptionResolver(new ObjectMapper()));
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        quoteClient = builder.createHttpClient(baseUrl, MarketQuoteClient.class);
        candleClient = builder.createHttpClient(baseUrl, CandleClient.class);
        hypeClient = builder.createHttpClient(baseUrl, HypeClient.class);
        moversClient = builder.createHttpClient(baseUrl, MoversClient.class);
        leaderboardClient = builder.createHttpClient(baseUrl, LeaderboardClient.class);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void getQuotesDecodesResponseAndForwardsApiKey() {
        List<MarketQuoteDto> quotes = quoteClient.getQuotes("Bearer jwt-token", "secret-key");

        assertThat(quotes).containsExactly(
                new MarketQuoteDto("PEPE", 12345L, 1.5, -2.25, 1000L, "2026-01-01T00:00:00Z"));
        CapturedRequest request = lastRequest();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/api/quotes");
        assertThat(request.query()).isNullOrEmpty();
        assertThat(request.header("Authorization")).isEqualTo("Bearer jwt-token");
        assertThat(request.header("X-API-Key")).isEqualTo("secret-key");
    }

    @Test
    void getQuotesOmitsApiKeyHeaderWhenNull() {
        quoteClient.getQuotes(null, null);

        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/quotes");
        assertThat(request.header("Authorization")).isNull();
        assertThat(request.header("X-API-Key")).isNull();
    }

    @Test
    void getCandlesSendsPathAndQueryParametersAndDecodesResponse() {
        List<CandleDto> candles = candleClient.getCandles(
                "Bearer jwt-token", "secret-key", "PEPE", "5m", "2026-01-01T00:00:00Z", "2026-01-01T01:00:00Z", 250);

        assertThat(candles).containsExactly(new CandleDto(
                "PEPE", "5m", "2026-01-01T00:00:00Z", 100, 120, 90, 110, 50, 5));
        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/candles/PEPE");
        assertThat(request.queryParams())
                .containsEntry("interval", "5m")
                .containsEntry("from", "2026-01-01T00:00:00Z")
                .containsEntry("to", "2026-01-01T01:00:00Z")
                .containsEntry("limit", "250");
        assertThat(request.header("Authorization")).isEqualTo("Bearer jwt-token");
        assertThat(request.header("X-API-Key")).isEqualTo("secret-key");
    }

    @Test
    void getCandlesOmitsOptionalRangeParametersAndSendsDefaults() {
        candleClient.getCandles("Bearer jwt-token", "secret-key", "PEPE", "1m", null, null, 100);

        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/candles/PEPE");
        assertThat(request.queryParams())
                .containsEntry("interval", "1m")
                .containsEntry("limit", "100")
                .doesNotContainKeys("from", "to");
    }

    @Test
    void getHypeDecodesResponseAndSendsQuery() {
        HypeDto hype = hypeClient.getHype("Bearer jwt-token", "secret-key", "PEPE", "15m");

        assertThat(hype).isEqualTo(new HypeDto(
                "PEPE", "15m", 10.5, 3, 1.25, 2.0, "VIRAL",
                new com.idfinance.bff.market_data.dto.hype.HypeTotalsDto(100, 20, 5),
                "2026-01-01T00:00:00Z"));
        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/hype/PEPE");
        assertThat(request.queryParams()).containsEntry("window", "15m");
        assertThat(request.header("Authorization")).isEqualTo("Bearer jwt-token");
        assertThat(request.header("X-API-Key")).isEqualTo("secret-key");
    }

    @Test
    void getHypeBatchSendsCommaJoinedTickersAndDecodesItems() {
        HypeBatchDto batch = hypeClient.getHypeBatch("Bearer jwt-token", "secret-key", "PEPE,DOGE", "15m");

        assertThat(batch.items()).hasSize(2);
        assertThat(batch.items().getFirst().ticker()).isEqualTo("PEPE");
        assertThat(batch.items().get(1).ticker()).isEqualTo("DOGE");
        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/hype");
        assertThat(request.queryParams())
                .containsEntry("tickers", "PEPE,DOGE")
                .containsEntry("window", "15m");
        assertThat(request.header("Authorization")).isEqualTo("Bearer jwt-token");
        assertThat(request.header("X-API-Key")).isEqualTo("secret-key");
    }

    @Test
    void getHypeSeriesDecodesPointsAndSendsQuery() {
        HypeSeriesDto series = hypeClient.getHypeSeries("Bearer jwt-token", "secret-key", "PEPE", "1h", "5m");

        assertThat(series).isEqualTo(new HypeSeriesDto("PEPE", "5m", List.of(
                new HypePointDto("2026-01-01T00:00:00Z", 12.5),
                new HypePointDto("2026-01-01T00:05:00Z", 0.0))));
        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/hype/PEPE/series");
        assertThat(request.queryParams())
                .containsEntry("window", "1h")
                .containsEntry("step", "5m");
        assertThat(request.header("Authorization")).isEqualTo("Bearer jwt-token");
        assertThat(request.header("X-API-Key")).isEqualTo("secret-key");
    }

    @Test
    void getTopMoversDecodesItemsAndSendsQuery() {
        MoversDto movers = moversClient.getTopMovers("Bearer jwt-token", "secret-key", "15m", "hype", 10, 2);

        assertThat(movers).isEqualTo(new MoversDto("15m", List.of(
                new MoverDto("PEPE", 5.0, 12345L, 10.5, 2.0, "VIRAL"))));
        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/analytics/top-movers");
        assertThat(request.queryParams())
                .containsEntry("window", "15m")
                .containsEntry("by", "hype")
                .containsEntry("limit", "10")
                .containsEntry("offset", "2");
        assertThat(request.header("Authorization")).isEqualTo("Bearer jwt-token");
        assertThat(request.header("X-API-Key")).isEqualTo("secret-key");
    }

    @Test
    void getLeaderboardDecodesEntriesAndSendsLimitedQuery() {
        LeaderboardDto leaderboard = leaderboardClient.getLeaderboard("Bearer jwt-token", "secret-key", 50);

        assertThat(leaderboard.asOf()).isEqualTo("2026-01-01T00:00:00Z");
        assertThat(leaderboard.entries()).containsExactly(new LeaderboardEntryDto(
                1, PLAYER_ID, "Alice", 1000000L, 500000L, 500000L));
        CapturedRequest request = lastRequest();
        assertThat(request.path()).isEqualTo("/api/leaderboard");
        assertThat(request.queryParams()).containsEntry("limit", "50");
        assertThat(request.header("Authorization")).isEqualTo("Bearer jwt-token");
        assertThat(request.header("X-API-Key")).isEqualTo("secret-key");
    }

    @Test
    void clientErrorProblemDetailsPassThrough() {
        assertThatThrownBy(() -> quoteClient.getQuotes("Bearer jwt-token", "fail-400"))
                .isInstanceOfSatisfying(ExchangeApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getCode()).isEqualTo("BAD_REQUEST");
                    assertThat(ex.getTitle()).isEqualTo("Invalid ticker");
                    assertThat(ex.getMessage()).isEqualTo("Ticker must not be blank");
                    assertThat(ex.getTraceId()).isEqualTo("trace-4xx");
                    assertThat(ex.getExtensions())
                            .containsEntry("title", "Invalid ticker")
                            .containsEntry("status", 400)
                            .containsEntry("detail", "Ticker must not be blank")
                            .containsEntry("httpStatus", 400)
                            .containsEntry("code", "BAD_REQUEST")
                            .containsEntry("traceId", "trace-4xx");
                });
    }

    @Test
    void serverErrorIsTranslatedToUnavailableTransientException() {
        assertThatThrownBy(() -> quoteClient.getQuotes("Bearer jwt-token", "fail-500"))
                .isInstanceOfSatisfying(TransientUpstreamException.class, ex -> {
                    assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.UNAVAILABLE);
                    assertThat(ex.getHttpStatus()).isEqualTo(503);
                    assertThat(ex.getCode()).isEqualTo("UPSTREAM_UNAVAILABLE");
                    assertThat(ex.getTraceId()).isEqualTo("trace-5xx");
                    assertThat(ex.getMessage()).isEqualTo("Upstream service is unavailable");
                    assertThat(ex.getExtensions())
                            .containsEntry("status", 503)
                            .containsEntry("httpStatus", 503)
                            .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                            .containsEntry("traceId", "trace-5xx")
                            .doesNotContainValue("Database at internal-secret-host:5432 failed")
                            .doesNotContainValue("Internal secret failure");
                });
    }

    private static CapturedRequest lastRequest() {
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

        String apiKey = headers.get("X-API-Key");
        if ("fail-400".equals(apiKey)) {
            respond(exchange, 400, """
                    {"title":"Invalid ticker","detail":"Ticker must not be blank",
                     "code":"BAD_REQUEST","traceId":"trace-4xx","status":400}
                    """);
            return;
        }
        if ("fail-500".equals(apiKey)) {
            respond(exchange, 500, """
                    {"title":"Internal secret failure",
                     "detail":"Database at internal-secret-host:5432 failed",
                     "code":"INTERNAL_ERROR","traceId":"trace-5xx","status":500}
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
        if ("GET".equals(method) && path.equals("/api/hype/PEPE/series")) {
            respond(exchange, 200, """
                    {"ticker":"PEPE","step":"5m","points":[
                      {"t":"2026-01-01T00:00:00Z","value":12.5},
                      {"t":"2026-01-01T00:05:00Z","value":0.0}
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
        respond(exchange, 404, "{\"title\":\"Not found\",\"status\":404}");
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
