package net.methanium.veiled.client.history;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.client.history.HistoryRetrySchedule.Due;
import net.methanium.veiled.client.history.HistoryRetrySchedule.State;
import org.junit.jupiter.api.Test;

class HistoryRetryScheduleTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final Duration BUSY = Duration.ofMillis(250);

    private final AtomicLong now = new AtomicLong();

    @Test
    void anExhaustedPageCycleRestartsAfterCooldown() {
        var schedule = new HistoryRetrySchedule(now::get, 1, TIMEOUT, BUSY, TIMEOUT);
        schedule.pageSent();
        now.addAndGet(TIMEOUT.toNanos());
        assertEquals(Due.DISCARD_ATTEMPT, schedule.poll());
        assertEquals(State.COOLDOWN, schedule.state());

        now.addAndGet(TIMEOUT.toNanos() - 1);
        assertEquals(Due.NONE, schedule.poll());
        now.incrementAndGet();
        assertEquals(Due.RESTART, schedule.poll());
        assertEquals(State.IDLE, schedule.state());
        assertEquals(Due.NONE, schedule.poll());
    }

    @Test
    void busyUsesItsOwnDelayAndSharesThePagesSendBudget() {
        var schedule = new HistoryRetrySchedule(now::get, 2, TIMEOUT, BUSY, TIMEOUT);
        schedule.pageSent();
        schedule.busy();
        now.addAndGet(BUSY.toNanos() - 1);
        assertEquals(Due.NONE, schedule.poll());
        now.incrementAndGet();
        assertEquals(Due.RESEND, schedule.poll());

        now.addAndGet(BUSY.toNanos());
        assertEquals(Due.NONE, schedule.poll());
        now.addAndGet(TIMEOUT.minus(BUSY).toNanos());
        assertEquals(Due.DISCARD_ATTEMPT, schedule.poll());
    }

    @Test
    void aNewPageGetsItsOwnBudgetAcrossClockWrap() {
        now.set(Long.MAX_VALUE - 1);
        var schedule = new HistoryRetrySchedule(now::get, 2, TIMEOUT, BUSY, TIMEOUT);
        for (int page = 0; page < 2; page++) {
            schedule.pageSent();
            now.addAndGet(TIMEOUT.toNanos());
            assertEquals(Due.RESEND, schedule.poll());
        }
    }

    @Test
    void terminalAndCancelledSchedulesDoNotSend() {
        var schedule = new HistoryRetrySchedule(now::get, 1, TIMEOUT, BUSY, TIMEOUT);
        schedule.pageSent();
        schedule.terminal();
        now.addAndGet(TIMEOUT.toNanos());
        assertEquals(State.TERMINAL, schedule.state());
        assertEquals(Due.NONE, schedule.poll());

        schedule.cooldown();
        schedule.cancel();
        now.addAndGet(TIMEOUT.toNanos());
        assertEquals(Due.NONE, schedule.poll());
        assertEquals(State.IDLE, schedule.state());
    }

    @Test
    void requiresPositivePolicyValues() {
        assertThrows(IllegalArgumentException.class,
            () -> new HistoryRetrySchedule(now::get, 0, TIMEOUT, BUSY, TIMEOUT));
        assertThrows(IllegalArgumentException.class,
            () -> new HistoryRetrySchedule(now::get, 1, TIMEOUT, Duration.ZERO, TIMEOUT));
    }
}
