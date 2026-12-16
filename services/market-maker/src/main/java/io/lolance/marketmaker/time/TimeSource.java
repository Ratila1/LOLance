package io.lolance.marketmaker.time;

import java.time.Instant;

/**
 * The only source of time in the engine: monotonic nanos for deadlines and backoff windows,
 * wall-clock instants for timestamps received from other services.
 *
 * <p>Injected everywhere it is needed so tests can control time instead of sleeping.</p>
 */
public interface TimeSource {

    /** Monotonic clock for measuring elapsed time; never goes backwards. */
    long nanoTime();

    Instant now();

    TimeSource SYSTEM = new TimeSource() {

        @Override
        public long nanoTime() {
            return System.nanoTime();
        }

        @Override
        public Instant now() {
            return Instant.now();
        }
    };
}
