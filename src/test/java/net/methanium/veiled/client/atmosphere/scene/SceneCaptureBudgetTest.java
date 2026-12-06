package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertFalse;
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
    void actorQuotaHasItsOwnDeadlineAndSharesRemainingTransfers() {
        var clock = new AtomicLong();
        var terrain = new SceneCaptureBudget(clock::get, 5, 1, 16);
        clock.set(5);
        assertFalse(terrain.hasCpuTime());
        assertTrue(terrain.reserveTransfer(12));
        var actors = terrain.forActors();
        assertTrue(actors.tryStartActor());
        assertFalse(actors.reserveTransfer(5));
        assertTrue(actors.reserveTransfer(4));
        assertFalse(terrain.reserveTransfer(1));
    }
}
