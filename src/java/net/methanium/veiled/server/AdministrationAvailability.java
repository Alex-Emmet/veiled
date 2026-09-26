package net.methanium.veiled.server;

public record AdministrationAvailability(
        boolean waitingOperational,
        boolean matchActive,
        boolean matchStarting,
        boolean failedStartCleanup,
        boolean editorOpen,
        boolean editorLoading,
        boolean editorCleanupPending,
        boolean canStart,
        boolean pendingCleanup) {

    public boolean canConfigureWaiting() {
        return waitingOperational;
    }

    public boolean canOpenEditor() {
        return waitingOperational && !editorOpen && !editorLoading;
    }

    public boolean canUseEditor() {
        return waitingOperational && editorOpen;
    }

    public boolean canCancelEditor() {
        return editorOpen || editorLoading;
    }

    public boolean canStop() {
        return matchActive || matchStarting;
    }
}
