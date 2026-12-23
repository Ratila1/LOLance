package io.lolance.notification.market;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.lolance.notification.config.NotificationProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarketDataQuotesClientTest {

    private WireMockServer server;

    @BeforeEach
    void setUp() {
        server = new WireMockServer(0);
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop();
    }

    @Test
    void parsesQuotesAndFiltersInvalidOrNonPositiveFairPrice() {
        server.stubFor(WireMock.get("/api/quotes")
                .willReturn(WireMock.okJson("""
                        [
                          {
                            "ticker": "CAPY",
                            "lastPriceMinor": 1000,
                            "change1mPct": 1.2,
                            "asOf": "2026-12-23T10:00:00Z",
                            "fairPriceMinor": 2450,
                            "hasTrades": false,
                            "initialPriceMinor": 1000
                          },
                          {
                            "ticker": "ZERO",
                            "lastPriceMinor": 1000,
                            "fairPriceMinor": 0,
                            "hasTrades": true
                          },
                          {
                            "ticker": " ",
                            "lastPriceMinor": 1000,
                            "fairPriceMinor": 5000,
                            "hasTrades": false
                          }
                        ]
                        """)));

        var client = new MarketDataQuotesClientImpl(props(Duration.ofSeconds(1), Duration.ofSeconds(2)));
        var quotes = client.fetchQuotes();

        assertThat(quotes).containsExactly(new MarketQuote("CAPY", 2450L, 1000L, false));
    }

    @Test
    void throwsOn503AndReadTimeout() {
        server.stubFor(WireMock.get("/api/quotes")
                .willReturn(WireMock.serviceUnavailable()));

        var client = new MarketDataQuotesClientImpl(props(Duration.ofSeconds(1), Duration.ofSeconds(2)));
        assertThatThrownBy(client::fetchQuotes)
                .isInstanceOf(RuntimeException.class);

        server.resetAll();
        server.stubFor(WireMock.get("/api/quotes")
                .willReturn(WireMock.okJson("[]").withFixedDelay(500)));

        var fastTimeoutClient = new MarketDataQuotesClientImpl(props(Duration.ofMillis(200), Duration.ofMillis(100)));
        assertThatThrownBy(fastTimeoutClient::fetchQuotes)
                .isInstanceOf(RuntimeException.class);
    }

    private NotificationProperties props(Duration connectTimeout, Duration readTimeout) {
        var marketPrice = new NotificationProperties.MarketPrice(
                true, Duration.ofSeconds(5), Duration.ofMinutes(5), connectTimeout, readTimeout);
        return new NotificationProperties(
                "log", null, null, null, null, null, null,
                "http://localhost:8081", "http://localhost:" + server.port(), "secret-token", marketPrice);
    }
}
