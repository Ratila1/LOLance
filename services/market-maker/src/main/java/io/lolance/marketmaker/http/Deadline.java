package io.lolance.marketmaker.http;

import io.lolance.marketmaker.time.TimeSource;

import java.time.Duration;

/**
 * One time budget for a whole quoting cycle, created once at the edge.
 *
 * <p>Every blocking call asks for {@code min(its own cap, what is left)}, so the budget shrinks as
 * the cycle proceeds and the cycle cannot outlive one refresh interval. A call is never sent with
 * less than {@link #MIN_USEFUL} left: it could not succeed and would only add load.</p>
 */
public final class Deadline {

    private static final Duration MIN_USEFUL = Duration.ofMillis(10);

    private final long expiresAtNanos;
    private final TimeSource time;

    private Deadline(long expiresAtNanos, TimeSource time) {
        this.expiresAtNanos = expiresAtNanos;
        this.time = time;
    }

    public static Deadline after(Duration budget, TimeSource time) {
        if (budget == null || budget.isNegative()) {
            throw new IllegalArgumentException("budget must be >= 0, got " + budget);
        }
        return new Deadline(time.nanoTime() + budget.toNanos(), time);
    }

    public Duration remaining() {
        long left = expiresAtNanos - time.nanoTime();
        return left <= 0 ? Duration.ZERO : Duration.ofNanos(left);
    }

    public boolean expired() {
        return remaining().isZero();
    }

    /**
     * @return the timeout to use for one call: the smaller of the call's own cap and the time left
     * @throws Exceeded when less than {@link #MIN_USEFUL} is left, before anything is sent
     */
    public Duration timeoutFor(String operation, Duration cap) {
        Duration left = remaining();
        if (left.compareTo(MIN_USEFUL) < 0) {
            throw new Exceeded(operation, left);
        }
        return left.compareTo(cap) < 0 ? left : cap;
    }

    /**
     * Waits for a pacer or a retry backoff, but never past the deadline: a wait that would not fit
     * fails the cycle instead of silently overrunning it.
     */
    public void sleep(Duration wait) {
        if (wait == null || wait.isZero() || wait.isNegative()) {
            return;
        }
        Duration left = remaining();
        if (wait.compareTo(left) >= 0) {
            throw new Exceeded("wait", left);
        }
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Exceeded("wait (interrupted)", Duration.ZERO);
        }
    }

    /** Thrown when the cycle has no useful time left; names the operation that ran out of budget. */
    public static final class Exceeded extends RuntimeException {

        private final String operation;
        private final Duration remaining;

        Exceeded(String operation, Duration remaining) {
            super("deadline exceeded before " + operation + " (" + remaining.toMillis() + " ms left)");
            this.operation = operation;
            this.remaining = remaining;
        }

        public String operation() {
            return operation;
        }

        public Duration remaining() {
            return this.remaining;
        }
    }
}
