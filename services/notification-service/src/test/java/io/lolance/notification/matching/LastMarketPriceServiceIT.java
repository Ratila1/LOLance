package io.lolance.notification.matching;

import io.lolance.notification.support.PostgresContainerBase;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static io.lolance.notification.db.Tables.LAST_MARKET_PRICES;
import static io.lolance.notification.db.Tables.LAST_PRICES;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class LastMarketPriceServiceIT extends PostgresContainerBase {

    @Autowired
    DSLContext dsl;

    @Autowired
    LastMarketPriceService lastMarketPriceService;

    @Test
    void tracksMarketPricesIndependentlyFromLastTradePrices() {
        String ticker = "MKT-IT";

        var first = lastMarketPriceService.prevAndSet(ticker, 15000L);
        assertThat(first.prevPrice()).isEmpty();
        assertThat(first.changed()).isFalse();

        var unchanged = lastMarketPriceService.prevAndSet(ticker, 15000L);
        assertThat(unchanged.prevPrice()).hasValue(15000L);
        assertThat(unchanged.changed()).isFalse();

        var updated = lastMarketPriceService.prevAndSet(ticker, 16500L);
        assertThat(updated.prevPrice()).hasValue(15000L);
        assertThat(updated.changed()).isTrue();

        assertThat(dsl.fetchCount(LAST_MARKET_PRICES, LAST_MARKET_PRICES.TICKER.eq(ticker))).isEqualTo(1);
        assertThat(dsl.fetchCount(LAST_PRICES, LAST_PRICES.TICKER.eq(ticker))).isZero();
    }
}
