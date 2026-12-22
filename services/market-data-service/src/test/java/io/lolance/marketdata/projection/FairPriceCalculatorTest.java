package io.lolance.marketdata.projection;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class FairPriceCalculatorTest {
    private final HypeCalculator hype = new HypeCalculator(1, 5, 20, 5, 5, 1.5, 0.5, 100);
    private final FairPriceCalculator pricing = new FairPriceCalculator(2.0, 40000, 0.4, 0.5, 6.0, "1m");

    @Test
    void matchesMarketMakerFormulaWithoutInventorySkew() {
        assertThat(pricing.fairPriceMinor(1000, 0.0, 1.0)).isEqualTo(1000L);
        assertThat(pricing.fairPriceMinor(0, 100.0, 1.0)).isZero();
        // 1000 * (1 + 2 * ln(1 + 298.7 / 40000)) = 1015
        assertThat(pricing.fairPriceMinor(1000, 298.7, 1.0)).isEqualTo(1015L);
    }

    @Test
    void calibratedCurveKeepsNormalDemandNearBaseAndCapsVirality() {
        assertThat(pricing.fairPriceMinor(1000, 778, 1.0)).isEqualTo(1039L);
        assertThat(pricing.fairPriceMinor(1000, 87_226, 12.15)).isEqualTo(3878L);
        assertThat(pricing.fairPriceMinor(1000, 1_882, 0.08)).isEqualTo(929L);
        assertThat(pricing.fairPriceMinor(1000, 500_000, 10.0)).isEqualTo(6000L);
    }

    @Test
    void momentumDeadbandAndConfidenceIgnoreSparseVelocitySpikes() {
        // A tiny ticker whose first reaction of the minute reports velocity 15 is not viral.
        assertThat(pricing.fairPriceMinor(1000, 272, 15.0)).isLessThan(1050L);
        // For the same level, a real fade is priced below the rising quote.
        assertThat(pricing.fairPriceMinor(1000, 100_000, 0.1))
                .isLessThan(pricing.fairPriceMinor(1000, 100_000, 3.0));
    }

    @Test
    void buildsContinuousFairPriceCandlesFromHypeHistory() {
        var mapper = new JsonMapper();
        long currentMinute = 1000L;
        long listedAtMs = (currentMinute - 2) * 60_000L;
        var rows = List.of(
                mapper.readTree("""
                        {"ticker":"PIN-031","minute":998,"views":20,"likes":0,"reposts":0}
                        """),
                mapper.readTree("""
                        {"ticker":"PIN-031","minute":999,"views":80,"likes":2,"reposts":0}
                        """),
                mapper.readTree("""
                        {"ticker":"PIN-031","minute":1000,"views":50,"likes":0,"reposts":0}
                        """));
        var history = hype.histories(rows, currentMinute).get("PIN-031");

        var candles = pricing.series("PIN-031", 1000, listedAtMs, history, hype, "1m", 60);

        assertThat(candles).hasSize(3);
        assertThat(candles.getFirst().open()).isEqualTo(1000L);
        assertThat(candles.getFirst().close()).isGreaterThan(1000L);
        assertThat(candles.get(1).open()).isEqualTo(candles.getFirst().close());
        assertThat(candles.get(1).close()).isGreaterThan(candles.get(1).open());
        assertThat(candles.get(2).open()).isEqualTo(candles.get(1).close());
        assertThat(candles.get(2).close()).isLessThan(candles.get(1).close());
        assertThat(candles.getLast().volume()).isZero();
        assertThat(candles.getLast().trades()).isZero();
        assertThat(Instant.parse(candles.getLast().openTime())).isEqualTo(Instant.ofEpochSecond(currentMinute * 60));
    }
}
