package io.lolance.notification.matching;

import org.junit.jupiter.api.Test;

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
        var id1 = NotificationIdFactory.ofDigest(subId, "2026-12-10", "run1");
        var id2 = NotificationIdFactory.ofDigest(subId, "2026-12-10", "run2");
        var id3 = NotificationIdFactory.ofDigest(subId, "2026-12-11", "run1");
        assertThat(id1).isNotEqualTo(id2);
        assertThat(id1).isNotEqualTo(id3);
        assertThat(id2).isNotEqualTo(id3);
    }
}