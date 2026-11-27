package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

import java.util.UUID;
import net.methanium.veiled.map.validation.ValidationReport;

public record MapEditorStatus(UUID administrator, UUID sessionId, long draftRevision,
        long viewRevision, boolean dirty, boolean canUndo, boolean canRedo,
        MapDefinition definition, ValidationReport validation, java.util.List<String> editorNames, boolean saving, String undoAuthor, long cartographyRevision,
        boolean canUndoCartography, boolean canRedoCartography,
        net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence evidence,
        net.methanium.veiled.map.authoring.progress.EditorSaveProgress saveProgress, long pathSourceRevision,
        Revision nativeSource, Revision publishedSource) {
    public MapEditorStatus(UUID administrator, UUID sessionId, long draftRevision, long viewRevision, boolean dirty,
            boolean canUndo, boolean canRedo, MapDefinition definition, ValidationReport validation, java.util.List<String> editorNames,
            boolean saving, String undoAuthor, long cartographyRevision, boolean canUndoCartography, boolean canRedoCartography) {
        this(administrator, sessionId, draftRevision, viewRevision, dirty, canUndo, canRedo, definition, validation, editorNames,
            saving, undoAuthor, cartographyRevision, canUndoCartography, canRedoCartography,
            net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence.EMPTY, null, 0, null, null);
    }
    public MapEditorStatus(UUID administrator, UUID sessionId, long draftRevision, long viewRevision, boolean dirty,
            boolean canUndo, boolean canRedo, MapDefinition definition, ValidationReport validation) {
        this(administrator, sessionId, draftRevision, viewRevision, dirty, canUndo, canRedo, definition, validation,
            java.util.List.of(), false, "", 0, false, false);
    }
    public MapEditorStatus(UUID administrator, UUID sessionId, long revision, boolean dirty,
            boolean canUndo, boolean canRedo, MapDefinition definition, ValidationReport validation) {
        this(administrator, sessionId, revision, revision, dirty, canUndo, canRedo, definition, validation);
    }
}
