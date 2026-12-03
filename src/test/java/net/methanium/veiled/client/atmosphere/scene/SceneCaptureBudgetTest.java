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
}
