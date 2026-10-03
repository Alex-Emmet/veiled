package net.methanium.veiled.world;

import java.util.List;

public record DynamicWorldDiagnostics(int activeRuntimes, int preparingRuntimes, int sourceSnapshots,
        int registeredRuntimeLevels, int releasedAwaitingCollection, List<RuntimeDiagnostic> runtimes) {
    public record RuntimeDiagnostic(String id, String releaseState, int players, int loadedChunks,
            boolean activeTickets) {}
}
