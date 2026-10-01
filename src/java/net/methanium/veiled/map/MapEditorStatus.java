package net.methanium.veiled.map;

import java.util.UUID;

import net.methanium.veiled.map.validation.ValidationReport;

public record MapEditorStatus(
        UUID administrator,
        UUID sessionId,
        long editorRevision,
        boolean dirty,
        boolean canUndo,
        boolean canRedo,
        MapDefinition definition,
        ValidationReport validation,
        String selectedMarker) {
    public MapEditorStatus(UUID administrator, UUID sessionId, long editorRevision, boolean dirty,
            boolean canUndo, boolean canRedo, MapDefinition definition, ValidationReport validation) {
        this(administrator, sessionId, editorRevision, dirty, canUndo, canRedo, definition, validation, "");
    }
}
