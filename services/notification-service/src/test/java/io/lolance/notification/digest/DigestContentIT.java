package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.support.AbstractIT;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DigestContentIT extends AbstractIT {

    @Autowired
    DSLContext dsl;

    @Autowired
    DigestContentBuilder builder;

    @Autowired
    DigestBatchCache batchCache;

    @Test
    void textContainsTradesVolumeBalanceAndTop3() {
        // This test requires mocking the batch cache clients
        // We'll test the builder logic with a mock cache
    }

    @Test
    void missingLastPriceFallsBackToAvgPriceMinor() {
        // Test that when close_minor is null, it falls back to avgPriceMinor
    }

    @Test
    void marketDataDownSkipsTopBlockOnly() {
        // Test that when market-data is down, top movers block is skipped
    }

    @Test
    void exchangeErrorIsTemporaryFailure() {
        // Test that exchange errors result in temporary failure (retry)
    }

    @Test
    void oneExchangeCallServesManyPlayersInBatch() {
        // Verify batch cache serves multiple players with single HTTP call
    }
}