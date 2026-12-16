package io.lolance.marketmaker.http;

import io.lolance.marketmaker.time.FakeTimeSource;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeadlineTest {

    private final FakeTimeSource time = new FakeTimeSource();

    @Test
    void remainingShrinksAsTimePasses() {
        Deadline deadline = Deadline.after(Duration.ofSeconds(2), time);

        assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(2));
        assertThat(deadline.expired()).isFalse();

        time.advance(Duration.ofMillis(1500));

        assertThat(deadline.remaining()).isEqualTo(Duration.ofMillis(500));
        assertThat(deadline.expired()).isFalse();
    }

    @Test
    void timeoutForReturnsTheSmallerOfTheCapAndTheRemainingBudget() {
        Deadline deadline = Deadline.after(Duration.ofSeconds(2), time);

        assertThat(deadline.timeoutFor("call", Duration.ofMillis(500))).isEqualTo(Duration.ofMillis(500));
        assertThat(deadline.timeoutFor("call", Duration.ofSeconds(10))).isEqualTo(Duration.ofSeconds(2));

        time.advance(Duration.ofMillis(1900));

        assertThat(deadline.timeoutFor("call", Duration.ofSeconds(10))).isEqualTo(Duration.ofMillis(100));
    }

    @Test
    void spentBudgetFailsBeforeTheCallIsSent() {
        Deadline deadline = Deadline.after(Duration.ofSeconds(1), time);
        time.advance(Duration.ofMillis(995));

        assertThatThrownBy(() -> deadline.timeoutFor("orderbook", Duration.ofSeconds(2)))
                .isInstanceOfSatisfying(Deadline.Exceeded.class, e -> {
                    // 5 ms left cannot carry a call: fail with a named operation instead of sending it.
                    assertThat(e.operation()).isEqualTo("orderbook");
                    assertThat(e.remaining()).isLessThan(Duration.ofMillis(10));
                });
    }

    @Test
    void waitingPastTheBudgetFailsInsteadOfSleeping() {
        Deadline deadline = Deadline.after(Duration.ofMillis(100), time);

        assertThatThrownBy(() -> deadline.sleep(Duration.ofSeconds(1)))
                .isInstanceOf(Deadline.Exceeded.class);
    }

    @Test
    void expiredOnceTheBudgetIsGone() {
        Deadline deadline = Deadline.after(Duration.ofMillis(50), time);

        time.advance(Duration.ofMillis(60));

        assertThat(deadline.expired()).isTrue();
        assertThat(deadline.remaining()).isZero();
    }
}
