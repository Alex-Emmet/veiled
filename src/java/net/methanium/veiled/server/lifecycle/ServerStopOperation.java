package net.methanium.veiled.server.lifecycle;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.connection.MinecraftPlayerDataSave;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;

public final class ServerStopOperation {
    public enum Phase { QUIESCING, OWNER_THREAD_DRAIN, DETACHED_STORAGE_DRAIN, BLOCKED, SETTLED }

    private final MinecraftServer server;
    private final ShutdownDeadline deadline;
    private final CompletableFuture<Void> settled = new CompletableFuture<>();
    private final CompletableFuture<Void> playerData = new CompletableFuture<>();
    private CompletableFuture<Void> detachedWork;
    private DetachedStorageDrain primaryStorage;
    private volatile Phase phase = Phase.QUIESCING;

    public ServerStopOperation(MinecraftServer server, ShutdownDeadline deadline) {
        this.server = server;
        this.deadline = deadline;
    }

    public Phase phase() { return phase; }
    public ShutdownDeadline deadline() { return deadline; }
    public CompletableFuture<Void> settled() { return settled.copy(); }
    public CompletableFuture<Void> playerData() { return playerData.copy(); }

    public void finishOwnerThread(Supplier<CompletableFuture<Void>> advance) {
        if (detachedWork != null) return;
        phase = Phase.OWNER_THREAD_DRAIN;
        drive("world and server cleanup", () -> {
            detachedWork = advance.get();
            return detachedWork != null;
        }, TimeUnit.MILLISECONDS.toNanos(10));

        if (server.getPlayerList() == null) {
            playerData.complete(null);
        } else {
            var saves = MinecraftPlayerDataSave.forServer(server);
            saves.veiled$captureShutdownPlayers(server.getPlayerList().getPlayers());
            saves.veiled$sealFinalCaptures();
            drive("final player capture", saves::veiled$advanceFinalCaptures, TimeUnit.SECONDS.toNanos(1));
            saves.veiled$persistence().drain().whenComplete((ignored, failure) -> {
                if (failure == null) playerData.complete(null);
                else playerData.completeExceptionally(failure);
            });
        }
    }

    private void drive(String description, BooleanSupplier ready, long interval) {
        var next = new long[] { System.nanoTime() };
        var reported = new boolean[1];
        server.managedBlock(() -> {
            long now = System.nanoTime();
            if (now - next[0] < 0) return false;
            next[0] = now + interval;
            if (ready.getAsBoolean()) {
                phase = Phase.OWNER_THREAD_DRAIN;
                return true;
            }
            if (!reported[0] && deadline.expired()) {
                reported[0] = true;
                phase = Phase.BLOCKED;
                Veiled.LOGGER.error("Server stop remains blocked on {}", description);
            }
            return false;
        });
    }

    public void closePrimarySave(LevelStorageAccess storage) {
        if (primaryStorage != null || settled.isDone()) return;
        if (detachedWork.isDone() && !detachedWork.isCompletedExceptionally()) {
            try {
                storage.close();
                phase = Phase.SETTLED;
                settled.complete(null);
                return;
            } catch (IOException failure) {
                Veiled.LOGGER.warn("Primary save close will retry", failure);
            }
        }

        phase = Phase.DETACHED_STORAGE_DRAIN;
        primaryStorage = DetachedStorageDrain.releaseAfterRetrying("primary save storage", detachedWork, storage);
        var released = primaryStorage.settled();
        released.whenComplete((ignored, failure) -> {
            if (failure == null) {
                phase = Phase.SETTLED;
                settled.complete(null);
            } else {
                phase = Phase.BLOCKED;
                Veiled.LOGGER.error("Primary save storage is still retained", failure);
            }
        });
        if (!deadline.await(server, () -> settled.isDone())) {
            Veiled.LOGGER.warn("Primary save remains locked after the shutdown deadline: {} {}", phase(), primaryStorage.current());
            if (!playerData.isDone() && server.getPlayerList() != null) {
                var persistence = MinecraftPlayerDataSave.forServer(server).veiled$persistence();
                Veiled.LOGGER.warn("Pending player data: {}", persistence.status());
            }
            if (server.isDedicatedServer()) server.managedBlock(settled::isDone);
        }
    }
}
