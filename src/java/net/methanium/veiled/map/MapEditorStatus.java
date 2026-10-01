package net.methanium.veiled.map;

import java.util.UUID;
import net.methanium.veiled.map.validation.ValidationReport;

public record MapEditorStatus(UUID administrator, UUID sessionId, long draftRevision,
        long viewRevision, boolean dirty, boolean canUndo, boolean canRedo,
        MapDefinition definition, ValidationReport validation) {
    public MapEditorStatus(UUID administrator, UUID sessionId, long revision, boolean dirty,
            boolean canUndo, boolean canRedo, MapDefinition definition, ValidationReport validation) {
        this(administrator, sessionId, revision, revision, dirty, canUndo, canRedo, definition, validation);
    }
}
