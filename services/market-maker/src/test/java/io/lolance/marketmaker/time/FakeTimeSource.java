package io.lolance.marketmaker.time;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deterministic clock for tests: {@link #advance(Duration)} moves both the monotonic nanos and the
 * wall-clock instant, so deadlines and staleness checks can be checked without sleeping.
 */
public final class FakeTimeSource implements TimeSource {

    private static final Instant EPOCH = Instant.parse("2026-12-16T00:10:00Z");

    private final Instant start;
    private final AtomicLong nanos = new AtomicLong(0L);

    public FakeTimeSource() {
        this(EPOCH);
    }

    public FakeTimeSource(Instant start) {
        this.start = start;
    }

    @Override
    public long nanoTime() {
        return nanos.get();
    }

    @Override
    public Instant now() {
        return start.plusNanos(nanos.get());
    }

    public void advance(Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }
}
