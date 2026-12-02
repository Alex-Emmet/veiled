package net.methanium.veiled.game.mechanics.resolution;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExactWorkTest {
    @Test
    void zeroAllowanceCompletesOnlyAlreadyCompletedOrEmptyWork() {
        var calls = new AtomicInteger();
        var zero = new ResolutionWorkBudget(0);
        var completed = ExactWork.completed(4);
        var once = ExactWork.once(calls::incrementAndGet);
        var empty = ExactWork.sequence(List.<Integer>of(), ExactWork::completed);
        var nonempty = ExactWork.sequence(List.of(1, 2), value -> {
            calls.incrementAndGet();
            return ExactWork.completed(value);
        });

        assertTrue(completed.advance(zero));
        assertEquals(4, completed.completedValue());
        assertTrue(empty.advance(zero));
        assertEquals(List.of(), empty.completedValue());
        assertFalse(once.advance(zero));
        assertFalse(once.advance(new ResolutionWorkBudget(1, () -> false)));
        assertFalse(nonempty.advance(zero));
        assertEquals(0, calls.get());
        assertEquals(1, once.finish());
        assertTrue(once.advance(zero));
        assertEquals(List.of(1, 2), nonempty.finish());
        assertEquals(3, calls.get());
    }

    @Test
    void completedChildIsRetainedUntilItsResultCanBeAdmitted() {
        var advances = new AtomicInteger();
        var reads = new AtomicInteger();
        ExactWork<Integer> child = new ExactWork<>() {
            public boolean advance(ResolutionWorkBudget budget) {
                advances.incrementAndGet();
                return true;
            }

            public Integer completedValue() { return reads.incrementAndGet(); }
        };

        var sequence = ExactWork.sequence(List.of(child), value -> value);
        assertFalse(sequence.advance(new ResolutionWorkBudget(1)));
        assertEquals(1, advances.get());
        assertEquals(0, reads.get());
        assertFalse(sequence.advance(new ResolutionWorkBudget(0)));
        assertTrue(sequence.advance(new ResolutionWorkBudget(1)));
        assertEquals(List.of(1), sequence.completedValue());
        assertTrue(sequence.advance(new ResolutionWorkBudget(0)));
        assertEquals(1, advances.get());
        assertEquals(1, reads.get());
    }

    @Test
    void everySliceBoundaryPreservesOrderFilteringAndCallbackCounts() {
        var inputs = List.of(4, 3, 2, 4, 1);
        var reference = ExactWork.sequence(inputs, value -> ExactWork.completed(value == 2 ? null : value)).finish();

        for (int firstAllowance = 0; firstAllowance <= inputs.size() * 4; firstAllowance++) {
            var creates = new AtomicInteger();
            var actions = new AtomicInteger();
            var maps = new AtomicInteger();
            var sequence = ExactWork.sequence(inputs, value -> {
                creates.incrementAndGet();
                return ExactWork.once(() -> {
                    actions.incrementAndGet();
                    return value;
                }).map(result -> {
                    maps.incrementAndGet();
                    return result == 2 ? null : result;
                });
            });

            boolean complete = sequence.advance(new ResolutionWorkBudget(firstAllowance));
            for (int slice = 0; !complete && slice < inputs.size() * 4; slice++) {
                assertFalse(sequence.advance(new ResolutionWorkBudget(0)));
                complete = sequence.advance(new ResolutionWorkBudget(1));
            }
            assertTrue(complete);
            assertEquals(reference, sequence.completedValue());
            assertEquals(inputs.size(), creates.get());
            assertEquals(inputs.size(), actions.get());
            assertEquals(inputs.size(), maps.get());
        }
    }

    @Test
    void failedActionAndContinuationCallbackAreNeverRetried() {
        var calls = new AtomicInteger();
        var failure = new IllegalArgumentException("failed");
        var batch = ExactWork.sequence(List.of(1), value -> ExactWork.once(() -> {
            calls.incrementAndGet();
            throw failure;
        }));
        var mapped = ExactWork.completed(1).map(value -> {
            calls.incrementAndGet();
            throw failure;
        });

        assertSame(failure, assertThrows(IllegalArgumentException.class, batch::finish));
        assertSame(failure, assertThrows(IllegalArgumentException.class, batch::finish));
        assertSame(failure, assertThrows(IllegalArgumentException.class, mapped::finish));
        assertSame(failure, assertThrows(IllegalArgumentException.class, mapped::finish));
        assertEquals(2, calls.get());
    }

    @Test
    void runningOnceRejectsReentryAndRetainsTheFailure() {
        var active = new AtomicReference<ExactWork<Object>>();
        active.set(ExactWork.once(() -> active.get().finish()));

        var failure = assertThrows(IllegalStateException.class, active.get()::finish);
        assertEquals("Reentrant ExactWork advance", failure.getMessage());
        assertSame(failure, assertThrows(IllegalStateException.class, active.get()::finish));
    }
}
