package net.methanium.veiled.server.setup;

import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.minecraft.server.MinecraftServer;

public final class RosterStorageShutdown {
    private final MinecraftServer server;
    private final LobbyRosterPersistence roster;
    private final KnownPlayerDirectory knownPlayers;
    private CompletableFuture<Void> drained;

    public RosterStorageShutdown(MinecraftServer server, LobbyRosterPersistence roster, KnownPlayerDirectory knownPlayers) {
        this.server = server;
        this.roster = roster;
        this.knownPlayers = knownPlayers;
    }

    public void begin() {
        if (drained == null) drained = CompletableFuture.allOf(knownPlayers.beginClose(), roster.beginClose());
    }

    public boolean poll() {
        return finish(new ShutdownDeadline(System.nanoTime(), System::nanoTime)).isSettled();
    }

    public DrainOutcome finish(ShutdownDeadline deadline) {
        begin();
        if (!deadline.await(server, drained::isDone)) {
            return DrainOutcome.retained("roster storage", "Roster or known-player writes still own storage");
        }
        try {
            knownPlayers.finishClose();
        } finally {
            roster.finishClose();
        }
        return DrainOutcome.settled("roster storage");
    }
}
