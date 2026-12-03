package net.methanium.veiled.infrastructure.world.runtime;

import java.util.List;

public record DynamicWorldDiagnostics(int activeRuntimes, int preparingRuntimes, int sourceSnapshots,
        int registeredRuntimeLevels, int releasedAwaitingCollection, List<RuntimeDiagnostic> runtimes, String recoveryState) {
    public DynamicWorldDiagnostics(int activeRuntimes, int preparingRuntimes, int sourceSnapshots,
            int registeredRuntimeLevels, int releasedAwaitingCollection, List<RuntimeDiagnostic> runtimes) {
        this(activeRuntimes, preparingRuntimes, sourceSnapshots, registeredRuntimeLevels, releasedAwaitingCollection,
            runtimes, "UNKNOWN");
    }
    public record RuntimeDiagnostic(String id, String releaseState, int players, int loadedChunks,
            boolean activeTickets, String flushStage) {}
}
