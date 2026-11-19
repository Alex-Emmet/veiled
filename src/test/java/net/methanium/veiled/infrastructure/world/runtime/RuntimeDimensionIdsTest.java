package net.methanium.veiled.infrastructure.world.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

final class RuntimeDimensionIdsTest {
    @Test
    void identifiesVeiledRuntimeDimensions() {
        assertTrue(RuntimeDimensionIds.isRuntime(Identifier.parse("veiled:runtime/match_123")));
        assertTrue(RuntimeDimensionIds.isRuntime("veiled:runtime/editor_abc"));
    }

    @Test
    void rejectsPermanentAndForeignDimensions() {
        assertFalse(RuntimeDimensionIds.isRuntime("minecraft:overworld"));
        assertFalse(RuntimeDimensionIds.isRuntime("veiled:lobby"));
        assertFalse(RuntimeDimensionIds.isRuntime("other:runtime/test"));
        assertFalse(RuntimeDimensionIds.isRuntime("not a valid identifier"));
    }

    @Test
    void createsIdentifiersAcceptedByClassifier() {
        var id = RuntimeDimensionIds.create("match_123");
        assertEquals("veiled:runtime/match_123", id.toString());
        assertTrue(RuntimeDimensionIds.isRuntime(id));
    }
}
