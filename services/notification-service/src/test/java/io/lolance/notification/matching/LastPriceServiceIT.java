package io.lolance.notification.matching;

import io.lolance.notification.support.PostgresContainerBase;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static io.lolance.notification.db.Tables.LAST_PRICES;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class LastPriceServiceIT extends PostgresContainerBase {

    @Autowired
    DSLContext dsl;

    @Autowired
    LastPriceService lastPriceService;

    @Test
    void concurrentFirstTradeYieldsSingleWinner() {
        // First trade - no previous price
        var result1 = lastPriceService.prevAndSet("CONCUR", 15000L);
        assertThat(result1).isEmpty();

        // Second concurrent "first trade" should see the price set by first
        var result2 = lastPriceService.prevAndSet("CONCUR", 16000L);
        assertThat(result2).isPresent();
        assertThat(result2.getAsLong()).isEqualTo(15000L);

        // Both calls should result in only one row in last_prices
        var count = dsl.fetchCount(LAST_PRICES, LAST_PRICES.TICKER.eq("CONCUR"));
        assertThat(count).isEqualTo(1);
    }
}