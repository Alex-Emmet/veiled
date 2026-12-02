package net.methanium.veiled.item;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

public final class ItemThrowTuningTest {
    @Test void stageAdvancesAtConfiguredBoundaries() {
        assertEquals(1, ItemThrowTuning.stageForTicks(0));
        assertEquals(1, ItemThrowTuning.stageForTicks(9));
        assertEquals(2, ItemThrowTuning.stageForTicks(10));
        assertEquals(3, ItemThrowTuning.stageForTicks(20));
        assertEquals(6, ItemThrowTuning.stageForTicks(50));
        assertEquals(6, ItemThrowTuning.stageForTicks(100));
    }

    @Test void negativeElapsedTimeCannotProduceInvalidStage() {
        assertEquals(1, ItemThrowTuning.stageForTicks(-1));
    }
}
