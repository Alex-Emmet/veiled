package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.world.WorldPurpose;

class EditorRuntimeRegistryTest {
    @Test
    void reportsRegisteredRuntime() {
        EditorRuntimeRegistry registry = new EditorRuntimeRegistry();
        assertFalse(registry.hasAny());

        UUID editor = UUID.randomUUID();
        RuntimeMap runtime = new RuntimeMap(null, "editor-test", null, WorldPurpose.EDIT);
        registry.bind(editor, runtime);

        assertTrue(registry.hasAny());
        assertEquals(1, registry.size());

        registry.remove(editor, runtime);
        assertFalse(registry.hasAny());
    }
}
