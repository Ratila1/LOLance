package io.lolance.notification.matching;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationIdFactoryTest {

    @Test
    void sameInputProducesSameHash() {
        var subId = UUID.randomUUID();
        var sourceId = "test-source";
        var id1 = NotificationIdFactory.of(subId, sourceId);
        var id2 = NotificationIdFactory.of(subId, sourceId);
        assertThat(id1).isEqualTo(id2);
    }

    @Test
    void differentSubscriptionProducesDifferentHash() {
        var id1 = NotificationIdFactory.of(UUID.randomUUID(), "source");
        var id2 = NotificationIdFactory.of(UUID.randomUUID(), "source");
        assertThat(id1).isNotEqualTo(id2);
    }

    @Test
    void differentSourceProducesDifferentHash() {
        var subId = UUID.randomUUID();
        var id1 = NotificationIdFactory.of(subId, "source1");
        var id2 = NotificationIdFactory.of(subId, "source2");
        assertThat(id1).isNotEqualTo(id2);
    }

    @Test
    void hashIs64HexChars() {
        var id = NotificationIdFactory.of(UUID.randomUUID(), "source");
        assertThat(id).hasSize(64);
        assertThat(id).matches("[0-9a-f]{64}");
    }

    @Test
    void digestIdsIncludeDayAndRunId() {
        var subId = UUID.randomUUID();
        var scheduled = NotificationIdFactory.ofDigest(subId, "2026-12-10", null);
        var id1 = NotificationIdFactory.ofDigest(subId, "2026-12-10", "run1");
        var id2 = NotificationIdFactory.ofDigest(subId, "2026-12-10", "run2");
        var id3 = NotificationIdFactory.ofDigest(subId, "2026-12-11", "run1");
        assertThat(scheduled).isEqualTo(NotificationIdFactory.of(subId, "2026-12-10"));
        assertThat(scheduled).isNotEqualTo(id1);
        assertThat(id1).isNotEqualTo(id2);
        assertThat(id1).isNotEqualTo(id3);
        assertThat(id2).isNotEqualTo(id3);
    }

    @Test
    void concurrentHashingProducesDeterministicIds() throws Exception {
        var subId = UUID.randomUUID();
        String expected = NotificationIdFactory.of(subId, "trade-concurrent-1");
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = java.util.stream.IntStream.range(0, 32)
                    .mapToObj(t -> executor.submit(() -> {
                        for (int i = 0; i < 500; i++) {
                            assertThat(NotificationIdFactory.of(subId, "trade-concurrent-1")).isEqualTo(expected);
                        }
                        return true;
                    }))
                    .toList();
            for (var f : futures) {
                assertThat(f.get()).isTrue();
            }
        }
    }

    @Test
    void marketPriceIdsAreDeterministicAndVaryByTimeAndPrice() {
        var subId = UUID.randomUUID();
        var t1 = Instant.parse("2026-12-23T10:00:00Z");
        var t2 = Instant.parse("2026-12-23T10:00:05Z");

        var id1 = NotificationIdFactory.ofMarketPrice(subId, t1, 15500L);
        var id1Dup = NotificationIdFactory.ofMarketPrice(subId, t1, 15500L);
        var idDiffTime = NotificationIdFactory.ofMarketPrice(subId, t2, 15500L);
        var idDiffPrice = NotificationIdFactory.ofMarketPrice(subId, t1, 15600L);

        assertThat(id1).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(id1).isEqualTo(id1Dup);
        assertThat(id1).isNotEqualTo(idDiffTime);
        assertThat(id1).isNotEqualTo(idDiffPrice);
    }
}