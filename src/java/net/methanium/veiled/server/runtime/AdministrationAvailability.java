package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import net.methanium.veiled.map.authoring.MapEditorWorkspace;

public record AdministrationAvailability(
        boolean waitingOperational,
        boolean matchActive,
        boolean matchStarting,
        boolean failedStartCleanup,
        boolean editorOpen,
        boolean editorLoading,
        boolean editorCleanupPending,
        boolean canStartMatch,
        boolean pendingCleanup,
        MapEditorWorkspace.State editorState,
        boolean previewOpen,
        boolean previewLoading) {

    public boolean canConfigureWaiting() {
        return waitingOperational;
    }

    public boolean canOpenEditor() {
        return waitingOperational && !editorOpen && !editorLoading && !previewOpen && !previewLoading;
    }

    public boolean canModifyEditor() {
        return waitingOperational && editorOpen && editorState == MapEditorWorkspace.State.READY;
    }

    public boolean canInspectEditor() {
        return editorOpen;
    }

    public boolean canCancelEditor() {
        return editorLoading || editorOpen && (editorState == MapEditorWorkspace.State.LOADING
            || editorState == MapEditorWorkspace.State.READY);
    }

    public boolean canStopMatch() {
        return matchActive || matchStarting;
    }

    public boolean canOpenPreview() {
        return waitingOperational && !editorOpen && !editorLoading && !previewOpen && !previewLoading;
    }

    public boolean canExitPreview() {
        return previewOpen || previewLoading;
    }
}
