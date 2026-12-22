package io.lolance.marketmaker;

import io.lolance.marketmaker.engine.QuotingEngine;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The context test that would have caught a broken property binding, a missing bean or a scheduler
 * that fires during startup. {@code mm.initial-delay-ms} is set to an hour so no cycle runs and no
 * call leaves the process.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "mm.exchange-url=http://127.0.0.1:1",
                "mm.market-data-url=http://127.0.0.1:1",
                "mm.refresh-ms=3600000",
                "mm.initial-delay-ms=3600000",
                "mm.cycle-budget-ms=1000"
        })
class MarketMakerApplicationTest {

    @Autowired
    private QuotingEngine engine;

    @Autowired
    private MeterRegistry registry;

    @Test
    void contextStartsWithTheEngineAndTheMetricSeriesWired() {
        assertThat(engine).isNotNull();
        assertThat(registry.get("mm.orders.placed")
                .tags("side", "BUY", "result", "success")
                .counter().count()).isZero();
        assertThat(registry.get("mm.cycle.finished").tag("result", "ok").counter().count()).isZero();
    }
}
