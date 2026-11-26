package net.methanium.veiled.server.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.server.ServerRuntime;
import org.junit.jupiter.api.Test;

class ServerNextTickQueueTest {
    @Test
    void newQueueIsEmpty() {
        assertEquals(0, new ServerNextTickQueue().size());
    }

    @Test
    void serverRuntimeDoesNotOwnStaticNextTickQueue() {
        for (var field : ServerRuntime.class.getDeclaredFields()) {
            assertFalse(Modifier.isStatic(field.getModifiers()) && field.getType() == ServerNextTickQueue.class,
                () -> "Static next-tick queue retains callbacks after server shutdown: " + field.getName());
        }
    }

    @Test
    void rotatesClassesAcrossTicksWhenEachUnitRunsPastTheDeadline() {
        var time = new AtomicLong();
        var queue = new ServerNextTickQueue(time::get);
        var order = new ArrayList<String>();
        long overruns = overruns();
        queue.admitWork(ServerNextTickQueue.Kind.EDITOR_PREPARATION, ExactWork.once(() -> {
            order.add("editor");
            time.addAndGet(3_000_000);
            return null;
        }));
        queue.admitWork(ServerNextTickQueue.Kind.EDITOR_PREPARATION, ExactWork.once(() -> {
            order.add("editor second");
            return null;
        }));
        queue.admitWork(ServerNextTickQueue.Kind.OTHER, ExactWork.once(() -> {
            order.add("other");
            return null;
        }));

        queue.dispatch(null);
        assertEquals(List.of("editor"), order);
        assertEquals(overruns + 1, overruns());
        queue.dispatch(null);
        assertEquals(List.of("editor", "other", "editor second"), order);
    }

    @Test
    void yieldsAfterItsOperationAllowanceAndResumesOnTheNextTick() {
        var queue = new ServerNextTickQueue(() -> 0L);
        var calls = new AtomicInteger();
        queue.admitWork(ServerNextTickQueue.Kind.OTHER, new ExactWork<>() {
            @Override
            public boolean advance(ResolutionWorkBudget budget) {
                while (calls.get() < 33 && budget.trySpend()) calls.incrementAndGet();
                return calls.get() == 33;
            }

            @Override public Void completedValue() { return null; }
        });

        queue.dispatch(null);
        assertEquals(32, calls.get());
        assertEquals(1, queue.size());
        queue.dispatch(null);
        assertEquals(33, calls.get());
        assertEquals(0, queue.size());
    }

    @Test
    void admitsNoWorkAfterDeadlineAndDefersTasksSubmittedDuringDispatch() {
        var time = new AtomicLong();
        var expire = new AtomicBoolean();
        var queue = new ServerNextTickQueue(() -> expire.get() ? time.getAndAdd(2_000_000) : time.get());
        var calls = new AtomicInteger();
        queue.admitWork(ServerNextTickQueue.Kind.OTHER, ExactWork.once(() -> {
            calls.incrementAndGet();
            queue.admitWork(ServerNextTickQueue.Kind.EDITOR_PREPARATION, ExactWork.once(() -> {
                calls.incrementAndGet();
                return null;
            }));
            return null;
        }));

        expire.set(true);
        queue.dispatch(null);
        assertEquals(0, calls.get());

        expire.set(false);
        queue.dispatch(null);
        assertEquals(1, calls.get());
        queue.dispatch(null);
        assertEquals(2, calls.get());
    }

    @Test
    void rejectsAndDiscardsWhenQueueIsClosed() {
        var queue = new ServerNextTickQueue(() -> 0L);
        var discarded = new AtomicInteger();
        var work = new ExactWork<Void>() {
            @Override public boolean advance(ResolutionWorkBudget budget) { throw new AssertionError("Discarded work ran"); }
            @Override public Void completedValue() { return null; }
            @Override public void cancel() { discarded.incrementAndGet(); }
        };
        queue.admitWork(ServerNextTickQueue.Kind.OTHER, work);
        assertEquals(1, queue.close());
        assertThrows(RejectedExecutionException.class, () -> queue.admitWork(ServerNextTickQueue.Kind.OTHER, work));

        assertEquals(2, discarded.get());
        assertEquals(0, queue.size());
    }

    private static long overruns() {
        return PerformanceRegistry.shared.snapshot().counters().getOrDefault(PerformanceCounter.SERVER_NEXT_TICK_OVERRUN, 0L);
    }
}
