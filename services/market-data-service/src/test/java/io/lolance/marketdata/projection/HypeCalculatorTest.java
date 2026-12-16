package io.lolance.marketdata.projection;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class HypeCalculatorTest {
    private final HypeCalculator calculator = new HypeCalculator(1, 5, 20, 5, 5, 1.5, 0.5, 100);

    @Test
    void decayTotalsAndSeriesUseDistinctWindows() {
        var mapper = new JsonMapper();
        var rows = List.of(
                mapper.readTree("""
                        {"ticker":"ABC","minute":60,"views":100,"likes":10,"reposts":1}
                        """),
                mapper.readTree("""
                        {"ticker":"ABC","minute":55,"views":10,"likes":0,"reposts":0}
                        """),
                mapper.readTree("""
                        {"ticker":"ABC","minute":-1,"views":17,"likes":0,"reposts":0}
                        """));
        var history = calculator.histories(rows, 60).get("ABC");
        var result = calculator.calculate("ABC", "15m", history, Instant.ofEpochSecond(3600));
        assertThat(result.index()).isEqualTo(175);
        assertThat(result.totals().views()).isEqualTo(127);
        assertThat(result.trend()).isEqualTo("VIRAL");
        assertThat(calculator.calculate("ABC", "5m", history, Instant.EPOCH).index()).isEqualTo(170);
        assertThat(calculator.series("ABC", history, "15m", "5m").points())
                .extracting(HypeCalculator.Point::value).containsExactly(0.0, 10.0, 170.0);
    }
}
