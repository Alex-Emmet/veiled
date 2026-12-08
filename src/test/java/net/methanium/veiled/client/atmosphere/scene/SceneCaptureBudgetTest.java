package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

final class SceneCaptureBudgetTest {
    @Test
    void independentlyBoundsExtractionAndPublication() {
        var clock = new AtomicLong(100);
        var budget = new SceneCaptureBudget(clock::get, 5, 1, 16);
        assertTrue(budget.tryStartActor());
        assertFalse(budget.tryStartActor());
        assertFalse(budget.reserveTransfer(17));
        assertTrue(budget.reserveTransfer(4));
        clock.set(105);
        assertFalse(budget.hasCpuTime());
        assertTrue(budget.reserveTransfer(12));
        assertFalse(budget.reserveTransfer(1));
    }

    @Test
    void reportsElapsedAndOvershootAtTheAdmissionBoundary() {
        var clock = new AtomicLong(100);
        var budget = new SceneCaptureBudget(clock::get, 5, 1, 16);

        clock.set(98);
        assertEquals(0, budget.elapsedNanos());
        assertEquals(5, budget.remainingNanos());

        clock.set(104);
        assertTrue(budget.hasCpuTime());
        assertEquals(1, budget.remainingNanos());
        assertEquals(new SceneCaptureBudget.CpuBudgetSample(4, 5, 0), budget.sample());

        clock.set(105);
        assertFalse(budget.hasCpuTime());
        assertEquals(0, budget.remainingNanos());
        assertEquals(new SceneCaptureBudget.CpuBudgetSample(5, 5, 0), budget.sample());

        clock.set(108);
        assertEquals(0, budget.remainingNanos());
        assertEquals(new SceneCaptureBudget.CpuBudgetSample(8, 5, 3), budget.sample());
    }

    @Test
    void attributesOvershootToTheNestedPhaseThatCrossedTheLimit() {
        var clock = new AtomicLong(100);
        var budget = new SceneCaptureBudget(clock::get, 5, 1, 16, true);

        long terrain = budget.startPhase();
        clock.set(104);
        long sprite = budget.startPhase();
        clock.set(106);
        budget.endPhase(SceneCaptureBudget.Phase.TERRAIN_SPRITE_CAPTURE, sprite);
        clock.set(108);
        budget.endPhase(SceneCaptureBudget.Phase.TERRAIN_CAPTURE, terrain);

        assertEquals(2, budget.phaseNanos(SceneCaptureBudget.Phase.TERRAIN_SPRITE_CAPTURE));
        assertEquals(8, budget.phaseNanos(SceneCaptureBudget.Phase.TERRAIN_CAPTURE));
        assertEquals(SceneCaptureBudget.Phase.TERRAIN_SPRITE_CAPTURE, budget.crossingPhase());
    }

    @Test
    void skipsPhaseClockReadsWhenProfilingIsOff() {
        var reads = new AtomicLong();
        var budget = new SceneCaptureBudget(reads::incrementAndGet, 5, 1, 16);

        long start = budget.startPhase();
        budget.endPhase(SceneCaptureBudget.Phase.UPLOAD, start);
        assertEquals(1, reads.get());
        assertEquals(0, budget.phaseNanos(SceneCaptureBudget.Phase.UPLOAD));
        assertNull(budget.crossingPhase());
    }
}
