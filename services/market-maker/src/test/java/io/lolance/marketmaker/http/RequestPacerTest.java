package io.lolance.marketmaker.http;

import io.lolance.marketmaker.time.FakeTimeSource;
import io.lolance.marketmaker.time.TimeSource;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestPacerTest {

    @Test
    void pacingThatDoesNotFitTheBudgetFailsInsteadOfSleeping() {
        RequestPacer pacer = new RequestPacer(1, new FakeTimeSource());
        Deadline deadline = Deadline.after(Duration.ofMillis(100), new FakeTimeSource());

        // The first call takes the slot that is already due, so it fits the budget...
        pacer.await(deadline);

        // ...but the next one is one full second away, far beyond the 100 ms the cycle has left.
        assertThatThrownBy(() -> pacer.await(deadline))
                .isInstanceOfSatisfying(Deadline.Exceeded.class,
                        e -> assertThat(e.operation()).isEqualTo("exchange rate pacing"));
    }

    @Test
    void requestsAreSpacedByTheConfiguredRate() {
        RequestPacer pacer = new RequestPacer(50, TimeSource.SYSTEM);
        Deadline deadline = Deadline.after(Duration.ofSeconds(5), TimeSource.SYSTEM);

        long start = System.nanoTime();
        for (int i = 0; i < 3; i++) {
            pacer.await(deadline);
        }
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        // 50 rps is one request every 20 ms; three calls need two intervals. Bounds are generous so
        // a busy CI runner cannot make this flaky, while a missing pacer would finish in ~0 ms.
        assertThat(elapsed).isGreaterThanOrEqualTo(Duration.ofMillis(35));
        assertThat(elapsed).isLessThan(Duration.ofSeconds(2));
    }
}
