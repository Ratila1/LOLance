package io.lolance.marketmaker.marketdata;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.lolance.marketmaker.config.MarketMakerProperties;
import io.lolance.marketmaker.http.Deadline;
import io.lolance.marketmaker.http.HttpClientConfig;
import io.lolance.marketmaker.http.HttpTransport;
import io.lolance.marketmaker.marketdata.MarketDataClient.HypeSignal;
import io.lolance.marketmaker.time.FakeTimeSource;
import io.lolance.marketmaker.time.TimeSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

class MarketDataClientTest {

    @RegisterExtension
    static final WireMockExtension MARKET_DATA = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static MarketMakerProperties properties(long hypeMaxAgeSeconds) {
        String url = MARKET_DATA.getRuntimeInfo().getHttpBaseUrl();
        return new MarketMakerProperties(
                url,
                url,
                "test-mm-api-key",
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
                hypeMaxAgeSeconds,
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

    private static MarketDataClient client(TimeSource time) {
        MarketMakerProperties properties = properties(600);
        return new MarketDataClient(properties,
                new HttpTransport(HttpClientConfig.newHttpClient(properties.connectTimeoutMs()),
                        HttpClientConfig.newJsonMapper()),
                time);
    }

    private static Deadline deadline() {
        return Deadline.after(Duration.ofSeconds(5), TimeSource.SYSTEM);
    }

    @Test
    void readsTheIndexField() {
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson("""
                {"window":"5m","items":[{"ticker":"STONKS","index":7.5,
                 "computedAt":"2026-12-16T00:05:00Z"}]}
                """)));

        Map<String, HypeSignal> hype = client(new FakeTimeSource()).fetchHype(List.of("STONKS"), deadline());

        assertThat(hype).containsEntry("STONKS", new HypeSignal(7.5, 1.0));
        MARKET_DATA.verify(getRequestedFor(urlPathEqualTo("/api/hype")));
    }

    @Test
    void readsVelocityForTheMomentumTerm() {
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson("""
                {"window":"1m","items":[{"ticker":"STONKS","index":7.5,"velocity":3.5,
                 "computedAt":"2026-12-16T00:05:00Z"}]}
                """)));

        Map<String, HypeSignal> hype = client(new FakeTimeSource()).fetchHype(List.of("STONKS"), deadline());

        assertThat(hype).containsEntry("STONKS", new HypeSignal(7.5, 3.5));
    }

    @Test
    void splitsLargeCatalogAndRetainsSuccessfulBatches() {
        var tickers = java.util.stream.IntStream.range(0, 201)
                .mapToObj(index -> "PIN-%03d".formatted(index)).toList();
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype"))
                .withQueryParam("tickers", equalTo(String.join(",", tickers.subList(0, 100))))
                .willReturn(okJson("""
                        {"items":[{"ticker":"PIN-000","index":7.5}]}
                        """)));
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype"))
                .withQueryParam("tickers", equalTo(String.join(",", tickers.subList(100, 200))))
                .willReturn(aResponse().withStatus(500)));
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype"))
                .withQueryParam("tickers", equalTo("PIN-200"))
                .willReturn(okJson("""
                        {"items":[{"ticker":"PIN-200","index":3.0}]}
                        """)));

        assertThat(client(new FakeTimeSource()).fetchHype(tickers, deadline()))
                .containsOnlyKeys("PIN-000", "PIN-200")
                .containsEntry("PIN-000", new HypeSignal(7.5, 1.0))
                .containsEntry("PIN-200", new HypeSignal(3.0, 1.0));
        MARKET_DATA.verify(3, getRequestedFor(urlPathEqualTo("/api/hype")));
    }

    @Test
    void fallsBackToHypeAndThenHypeIndex() {
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson("""
                {"items":[
                  {"ticker":"A","hype":3.0,"computedAt":"2026-12-16T00:05:00Z"},
                  {"ticker":"B","hypeIndex":4.5,"computedAt":"2026-12-16T00:05:00Z"},
                  {"ticker":"C","index":null,"hype":null,"hypeIndex":null}
                ]}
                """)));

        Map<String, HypeSignal> hype = client(new FakeTimeSource()).fetchHype(List.of("A", "B", "C"), deadline());

        assertThat(hype).containsEntry("A", new HypeSignal(3.0, 1.0))
                .containsEntry("B", new HypeSignal(4.5, 1.0))
                .doesNotContainKey("C");
    }

    @Test
    void staleSampleIsDroppedSoTheBotDoesNotQuoteOnOldNews() {
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson("""
                {"items":[
                  {"ticker":"FRESH","index":2.0,"computedAt":"2026-12-16T00:05:00Z"},
                  {"ticker":"STALE","index":99.0,"computedAt":"2025-01-01T00:00:00Z"}
                ]}
                """)));

        Map<String, HypeSignal> hype = client(new FakeTimeSource()).fetchHype(List.of("FRESH", "STALE"), deadline());

        assertThat(hype).containsOnlyKeys("FRESH");
    }

    @Test
    void sampleWithoutTimestampIsTreatedAsFresh() {
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson("""
                {"items":[{"ticker":"STONKS","index":1.5}]}
                """)));

        assertThat(client(new FakeTimeSource()).fetchHype(List.of("STONKS"), deadline()))
                .containsEntry("STONKS", new HypeSignal(1.5, 1.0));
    }

    @Test
    void non200DegradesToNoHype() {
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(
                aResponse().withStatus(503).withHeader("Content-Type", "application/problem+json")));

        assertThat(client(new FakeTimeSource()).fetchHype(List.of("STONKS"), deadline())).isEmpty();
    }

    @Test
    void garbageJsonDegradesToNoHype() {
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson("{not json")));

        assertThat(client(new FakeTimeSource()).fetchHype(List.of("STONKS"), deadline())).isEmpty();
    }

    @Test
    void batchWithoutItemsDegradesToNoHype() {
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson("{\"window\":\"5m\"}")));

        assertThat(client(new FakeTimeSource()).fetchHype(List.of("STONKS"), deadline())).isEmpty();
    }

    @Test
    void blankTickerIsIgnored() {
        MARKET_DATA.stubFor(get(urlPathEqualTo("/api/hype")).willReturn(okJson("""
                {"items":[{"ticker":"","index":1.0},{"ticker":"A","index":2.0}]}
                """)));

        assertThat(client(new FakeTimeSource()).fetchHype(List.of("A"), deadline()))
                .containsExactly(Map.entry("A", new HypeSignal(2.0, 1.0)));
    }

    @Test
    void noTickersMeansNoRequest() {
        assertThat(client(new FakeTimeSource()).fetchHype(List.of(), deadline())).isEmpty();

        MARKET_DATA.verify(0, getRequestedFor(urlPathEqualTo("/api/hype")));
    }
}
