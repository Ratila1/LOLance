package com.idfinance.bff.market_data.validator;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarketDataRequestValidatorTest {

    private final MarketDataRequestValidator validator = new MarketDataRequestValidator();

    @Test
    void validatesTickersWindowsAndSeriesSteps() {
        validator.validateTicker("PEPE");
        validator.validateTicker("A1");
        validator.validateWindow("1m");
        validator.validateWindow("1h");
        validator.validateHypeSeries("PEPE", "1h", "1m");
        validator.validateHypeSeries("PEPE", "15m", "15m");

        assertThatThrownBy(() -> validator.validateTicker(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> validator.validateTicker("too-long-ticker"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> validator.validateTicker("pepe"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> validator.validateWindow("2s"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("window");
        assertThatThrownBy(() -> validator.validateHypeSeries("PEPE", "15m", "1h"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("step");
        assertThatThrownBy(() -> validator.validateHypeSeries("PEPE", "1h", "2m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("step");
    }

    @Test
    void validatesCandleRangeAndOptionalInstants() {
        validator.validateCandles("PEPE", "1m", null, null, 1);
        validator.validateCandles("PEPE", "5m", "2026-01-01T00:00:00Z", null, 1000);
        validator.validateCandles("PEPE", "1h", null, "2026-01-01T00:00:00Z", 100);
        validator.validateCandles("PEPE", "1h", "2026-01-01T00:00:00Z", "2026-01-01T00:00:01Z", 100);

        assertThatThrownBy(() -> validator.validateCandles("PEPE", "2m", null, null, 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("interval");
        assertThatThrownBy(() -> validator.validateCandles("PEPE", "1m", null, null, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> validator.validateCandles("PEPE", "1m", null, null, 1001))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> validator.validateCandles("PEPE", "1m", "not-a-date", null, 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("from");
        assertThatThrownBy(() -> validator.validateCandles("PEPE", "1m", null, " ", 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("to");
        assertThatThrownBy(() -> validator.validateCandles(
                "PEPE", "1m", "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("before");
        assertThatThrownBy(() -> validator.validateCandles(
                "PEPE", "1m", "2026-01-02T00:00:00Z", "2026-01-01T00:00:00Z", 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("before");
    }

    @Test
    void validatesMoversAndLeaderboardPagination() {
        validator.validateTicker("PIN-ABCDEF");
        validator.validateTopMovers("24h", "price", 100, 0);
        validator.validateTopMovers("15m", "price", 1, 0);
        validator.validateTopMovers("1h", "hype", 100, 10);
        validator.validateTopMovers("5m", "velocity", 10, 0);
        validator.validateLeaderboard(1);
        validator.validateLeaderboard(100);

        assertThatThrownBy(() -> validator.validateTopMovers("2s", "price", 10, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("window");
        assertThatThrownBy(() -> validator.validateTopMovers("15m", "volume", 10, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("by");
        assertThatThrownBy(() -> validator.validateTopMovers("15m", "price", 0, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> validator.validateTopMovers("15m", "price", 101, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> validator.validateTopMovers("15m", "price", 10, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("offset");
        assertThatThrownBy(() -> validator.validateLeaderboard(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> validator.validateLeaderboard(101))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
    }

    @Test
    void normalizesBatchTickersTrimDedupeAndOrderPreserved() {
        assertThat(validator.normalizeTickers(List.of(" PEPE ", "DOGE", "PEPE", "DOGE")))
                .containsExactly("PEPE", "DOGE");
        assertThat(validator.joinTickers(List.of(" PEPE ", "DOGE", "PEPE")))
                .isEqualTo("PEPE,DOGE");

        assertThatThrownBy(() -> validator.normalizeTickers(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tickers");
        assertThatThrownBy(() -> validator.normalizeTickers(List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tickers");
        assertThatThrownBy(() -> validator.normalizeTickers(Arrays.asList("PEPE", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> validator.normalizeTickers(List.of("PEPE", " ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> validator.normalizeTickers(List.of("PEPE", "bad!")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        List<String> tooMany = java.util.stream.IntStream.range(0, 101)
                .mapToObj(index -> "T" + index)
                .toList();
        assertThatThrownBy(() -> validator.normalizeTickers(tooMany))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("100");
    }
}
