package io.lolance.marketmaker.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarketMakerPropertiesTest {

    private static MarketMakerProperties properties(String exchangeUrl, String marketDataUrl,
                                                    long levelSize, String hypeWindow) {
        return new MarketMakerProperties(
                exchangeUrl,
                marketDataUrl,
                "secret-api-key",
                5000,
                1000,
                1,
                3,
                levelSize,
                2.0,
                40000.0,
                0.4,
                0.5,
                6.0,
                1,
                0.2,
                20000,
                hypeWindow,
                600,
                2000,
                1000,
                2000,
                30,
                40,
                60,
                0.01,
                5,
                60_000,
                30_000);
    }

    private static MarketMakerProperties valid() {
        return properties("http://localhost:8081", "http://localhost:8083", 100, "1m");
    }

    @Test
    void acceptsExchangeAndMarketDataContractBoundsAndMasksTheApiKey() {
        MarketMakerProperties properties = valid();

        assertThat(properties.exchangeUrl()).isEqualTo("http://localhost:8081");
        assertThat(properties.hypeWindow()).isEqualTo("1m");
        assertThat(properties.toString()).doesNotContain("secret-api-key");
    }

    @Test
    void blankHypeWindowDefaultsToOneMinuteButUnsupportedWindowIsRejected() {
        assertThat(properties("http://localhost:8081", "http://localhost:8083", 100, " ").hypeWindow())
                .isEqualTo("1m");
        assertThatThrownBy(() -> properties("http://localhost:8081", "http://localhost:8083", 100, "2m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mm.hype-window");
    }

    @Test
    void levelSizeOutsideTheExchangeOrderLimitIsRejected() {
        assertThatThrownBy(() -> properties("http://localhost:8081", "http://localhost:8083", 0, "1m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mm.level-size");
        assertThatThrownBy(() -> properties("http://localhost:8081", "http://localhost:8083", 10_001, "1m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mm.level-size");
        assertThat(properties("http://localhost:8081", "http://localhost:8083", 10_000, "1m").levelSize())
                .isEqualTo(10_000);
    }

    @Test
    void urlsMustBeAbsoluteHttpUrls() {
        assertThatThrownBy(() -> properties("", "http://localhost:8083", 100, "1m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mm.exchange-url");
        assertThatThrownBy(() -> properties("localhost:8081", "http://localhost:8083", 100, "1m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mm.exchange-url");
        assertThatThrownBy(() -> properties("http://localhost:8081", "ftp://localhost:8083", 100, "1m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mm.market-data-url");
        assertThatThrownBy(() -> properties("http://localhost:8081", "http:///missing-host", 100, "1m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mm.market-data-url");
    }
}
