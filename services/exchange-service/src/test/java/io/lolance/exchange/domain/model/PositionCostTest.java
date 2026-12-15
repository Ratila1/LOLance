package io.lolance.exchange.domain.model;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PositionCostTest {

    @Test
    void buySeries_truncationOnlyAtRead_sellsKeepExactBasis() {
        UUID p = UUID.randomUUID();
        Position pos = new Position(p, "PEPE", 0, 0, 0);
        pos = pos.acquired(1, 101);
        pos = pos.acquired(1, 100);
        assertThat(pos.costMinor()).isEqualTo(201L);
        assertThat(pos.avgPriceMinor()).isEqualTo(100L); // 201/2 truncated at read only

        // Sell 1: proportional reduction leaves 201 - 201*1/2 = 101 cost for remaining 1.
        long remainingCost = pos.costAfterSelling(1);
        assertThat(remainingCost).isEqualTo(101L);
        Position afterSell = new Position(p, "PEPE", pos.quantity() - 1, 0, remainingCost);
        assertThat(afterSell.avgPriceMinor()).isEqualTo(101L);

        // Sell last: full exit zeroes residue.
        assertThat(afterSell.costAfterSelling(1)).isZero();
    }

    @Test
    void zeroQuantity_avgIsZero() {
        assertThat(new Position(UUID.randomUUID(), "PEPE", 0, 0, 0).avgPriceMinor()).isZero();
    }
}
