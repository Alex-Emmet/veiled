package net.methanium.veiled.map;

import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.RuntimeMap;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import org.junit.jupiter.api.Test;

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

    @Test void physicalChangesAdvanceRevisionAndRemovalResetsIt() {
        var registry = new EditorRuntimeRegistry();
        UUID editor = UUID.randomUUID();
        var runtime = new RuntimeMap(null, "editor_test", null, WorldPurpose.EDIT);
        registry.bind(editor, runtime);
        assertEquals(0, registry.worldRevision(editor));
        registry.markWorldChanged(editor);
        registry.markWorldChanged(editor);
        assertEquals(2, registry.worldRevision(editor));
        assertFalse(registry.remove(editor, new RuntimeMap(null, "other", null, WorldPurpose.EDIT)));
        assertEquals(2, registry.worldRevision(editor));
        assertTrue(registry.remove(editor, runtime));
        assertEquals(0, registry.worldRevision(editor));
        registry.bind(editor, runtime);
        registry.markWorldChanged(editor);
        assertSame(runtime, registry.remove(editor));
        assertEquals(0, registry.worldRevision(editor));
    }
}
