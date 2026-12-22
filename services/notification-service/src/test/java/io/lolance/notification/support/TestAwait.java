package io.lolance.notification.support;

import java.time.Duration;
import java.util.function.BooleanSupplier;

/**
 * Minimal polling helper for integration tests that wait for asynchronous Kafka consumers.
 * AssertJ has no built-in awaitility here, and fixed sleeps make the tests flaky while the
 * consumer group is rebalancing.
 */
public final class TestAwait {

    private static final Duration POLL_INTERVAL = Duration.ofMillis(100);

    private TestAwait() {
    }

    public static void until(String description, Duration timeout, BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(POLL_INTERVAL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for " + description, e);
            }
        }
        throw new AssertionError("Timed out after " + timeout + " waiting for " + description);
    }
}
