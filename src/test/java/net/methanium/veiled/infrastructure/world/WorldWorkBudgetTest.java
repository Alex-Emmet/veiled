package net.methanium.veiled.infrastructure.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class WorldWorkBudgetTest {
    @Test
    void blockedProbesAndActionsConsumeIndependentSharedAllowances() {
        var clock = new AtomicLong();
        var budget = new WorldWorkBudget(clock::get, 100, 2, 1);

        assertTrue(budget.tryProbe());
        assertTrue(budget.tryProbe());
        assertFalse(budget.tryProbe());
        assertTrue(budget.tryAction());
        assertFalse(budget.tryAction());
        assertEquals(100L, budget.remainingNanos());
    }

    @Test
    void remainingCountersCannotAdmitWorkAfterTheSharedDeadline() {
        var clock = new AtomicLong(1000);
        var budget = new WorldWorkBudget(clock::get, 10, 4, 2);

        clock.set(1009);
        assertTrue(budget.tryProbe());
        clock.incrementAndGet();
        assertFalse(budget.tryProbe());
        assertFalse(budget.tryAction());
        assertEquals(0, budget.remainingNanos());
    }
}
