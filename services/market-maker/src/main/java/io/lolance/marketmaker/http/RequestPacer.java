package io.lolance.marketmaker.http;

import io.lolance.marketmaker.time.TimeSource;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Client-side pacing for the exchange's per-player rate limit (50 rps for MARKET_MAKER).
 *
 * <p>Each call reserves the next slot {@code interval} apart. Waiting for a slot that does not fit
 * the cycle budget fails fast instead of overrunning the cycle.</p>
 */
public final class RequestPacer {

    private final long intervalNanos;
    private final TimeSource time;
    private final AtomicLong nextSlotNanos;

    public RequestPacer(int permitsPerSecond, TimeSource time) {
        if (permitsPerSecond < 1) {
            throw new IllegalArgumentException("permitsPerSecond must be >= 1, got " + permitsPerSecond);
        }
        this.intervalNanos = 1_000_000_000L / permitsPerSecond;
        this.time = time;
        this.nextSlotNanos = new AtomicLong(time.nanoTime());
    }

    public void await(Deadline deadline) {
        long now = time.nanoTime();
        long slot = nextSlotNanos.getAndUpdate(current -> Math.max(current, now) + intervalNanos);
        long waitNanos = slot - now;
        if (waitNanos <= 0) {
            return;
        }
        Deadline.Exceeded exceeded = new Deadline.Exceeded("exchange rate pacing", deadline.remaining());
        if (waitNanos >= deadline.remaining().toNanos()) {
            throw exceeded;
        }
        deadline.sleep(Duration.ofNanos(waitNanos));
    }
}
