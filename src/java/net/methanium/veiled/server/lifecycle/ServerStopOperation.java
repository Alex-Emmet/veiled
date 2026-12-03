package net.methanium.veiled.server.lifecycle;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseState;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseStatus;
import net.methanium.veiled.server.connection.MinecraftPlayerDataSave;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;

public final class ServerStopOperation {
    public enum Phase { QUIESCING, OWNER_THREAD_DRAIN, DETACHED_STORAGE_DRAIN, PRIMARY_SAVE_SETTLED, BLOCKED, SETTLED }

    private final MinecraftServer server;
    private final ShutdownDeadline deadline;
    private final CompletableFuture<Void> settled = new CompletableFuture<>();
    private final CompletableFuture<Void> finalRelease = new CompletableFuture<>();
    private final CompletableFuture<Void> playerData = new CompletableFuture<>();
    private CompletableFuture<Void> detachedWork;
    private volatile PrimarySaveRelease primaryStorage;
    private boolean finalReleaseStarted;
    private final Path primaryPath;
    private final RuntimeException primaryIdentityFailure;
    private volatile Phase phase = Phase.QUIESCING;
    private volatile DrainOutcome ownerThread = DrainOutcome.retained("owner thread", "Quiescing");

    public ServerStopOperation(MinecraftServer server, ShutdownDeadline deadline, LevelStorageAccess primaryStorage) {
        this.server = server;
        this.deadline = deadline;
        Path path = primaryStorage.getLevelDirectory().path().toAbsolutePath().normalize();
        RuntimeException failure = null;
        try {
            path = primarySavePath(primaryStorage);
        } catch (RuntimeException unresolved) {
            failure = unresolved;
        }
        primaryPath = path;
        primaryIdentityFailure = failure;
    }

    public Phase phase() {
        if (finalRelease.isDone()) return finalRelease.isCompletedExceptionally() ? Phase.BLOCKED : Phase.SETTLED;
        var primary = primaryStorage;
        return primary != null && primary.status().state() == ReleaseState.BLOCKED ? Phase.BLOCKED : phase;
    }

    public ShutdownDeadline deadline() { return deadline; }
    public CompletableFuture<Void> settled() { return settled.copy(); }
    public CompletableFuture<Void> playerData() { return playerData.copy(); }

    public static Path primarySavePath(LevelStorageAccess storage) {
        try {
            return storage.getLevelDirectory().path().toRealPath();
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not resolve primary save identity", failure);
        }
    }

    public ReleaseStatus primarySaveStatus() {
        var primary = primaryStorage;
        return primary == null ? null : primary.status();
    }

    public ServerShutdown.Report report() {
        var primary = primarySaveStatus();
        if (primary == null) {
            var save = DrainOutcome.retained(primaryPath.toString(), "Waiting for Minecraft's primary storage close");
            return new ServerShutdown.Report(List.of(ownerThread), List.of(save));
        }
        var save = new DrainOutcome(switch (primary.state()) {
            case RELEASED -> DrainOutcome.State.SETTLED;
            case BLOCKED -> DrainOutcome.State.FAILED;
            default -> DrainOutcome.State.RETAINED_PENDING;
        }, primary.resource(), primary.toString());
        var resources = switch (finalRelease.state()) {
            case SUCCESS -> DrainOutcome.settled("final storage");
            case FAILED -> DrainOutcome.failed("final storage", finalRelease.exceptionNow());
            default -> DrainOutcome.retained("final storage", "Waiting for save, recap, player and profile storage");
        };
        return new ServerShutdown.Report(List.of(ownerThread), List.of(save, resources));
    }

    public boolean ownsPrimarySave(Path path) {
        return path.equals(primaryPath) && finalRelease.state() != java.util.concurrent.Future.State.SUCCESS;
    }

    public void finishOwnerThread(Supplier<CompletableFuture<Void>> advance) {
        requireOwnerThread();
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
        ownerThread = DrainOutcome.settled("owner thread");
    }

    private void drive(String description, BooleanSupplier ready, long interval) {
        ownerThread = DrainOutcome.retained(description, "Waiting for owner-thread work");
        var next = new long[] { System.nanoTime() };
        var reported = new boolean[1];
        var ownerFailure = new RuntimeException[1];
        server.managedBlock(() -> {
            long now = System.nanoTime();
            if (now - next[0] < 0) return false;
            next[0] = now + interval;
            try {
                if (ready.getAsBoolean()) {
                    phase = Phase.OWNER_THREAD_DRAIN;
                    return true;
                }
                ownerFailure[0] = null;
            } catch (RuntimeException failure) {
                if (ownerFailure[0] == null) Veiled.LOGGER.error("Server stop owner failed during " + description, failure);
                ownerFailure[0] = failure;
                ownerThread = DrainOutcome.failed(description, failure);
            }
            if (!reported[0] && deadline.expired()) {
                reported[0] = true;
                phase = Phase.BLOCKED;
                Veiled.LOGGER.error("Server stop remains blocked on " + description, ownerFailure[0]);
            }
            return false;
        });
    }

    public void closePrimarySave(LevelStorageAccess storage) {
        requireOwnerThread();
        if (primaryStorage != null) return;
        var dependencies = CompletableFuture.allOf(detachedWork, playerData);
        PrimarySaveRelease.Adapter adapter;
        try {
            if (primaryIdentityFailure != null) throw primaryIdentityFailure;
            adapter = MinecraftPrimarySaveRelease.forStorage(storage);
        } catch (RuntimeException | LinkageError failure) {
            adapter = new PrimarySaveRelease.Adapter() {
                @Override public String stage() { return "identify primary storage"; }
                @Override public PrimarySaveRelease.Outcome tryRelease() {
                    return new PrimarySaveRelease.Uncertain(failure);
                }
            };
        }
        phase = Phase.DETACHED_STORAGE_DRAIN;
        primaryStorage = new PrimarySaveRelease(primaryPath, adapter, DetachedStorageDrain.cleanupSchedule());
        primaryStorage.settled().thenRun(() -> {
            phase = Phase.PRIMARY_SAVE_SETTLED;
            settled.complete(null);
        });
        primaryStorage.start(dependencies);
        if (!deadline.await(server, this::primaryAttemptReturned)) {
            Veiled.LOGGER.warn("Primary save release remains pending after the shutdown deadline: {}", primarySaveStatus());
            if (!playerData.isDone() && server.getPlayerList() != null) {
                var persistence = MinecraftPlayerDataSave.forServer(server).veiled$persistence();
                Veiled.LOGGER.warn("Pending player data: {}", persistence.status());
            }
            if (server.isDedicatedServer()) server.managedBlock(this::primaryAttemptReturned);
        }
    }

    private boolean primaryAttemptReturned() {
        return settled.isDone() || primaryStorage.status().state() == ReleaseState.BLOCKED;
    }

    public CompletableFuture<Void> releaseFinalResources(Supplier<CompletableFuture<Void>> release) {
        requireOwnerThread();
        if (!finalReleaseStarted) {
            finalReleaseStarted = true;
            if (primaryStorage == null) {
                phase = Phase.BLOCKED;
                Veiled.LOGGER.error("Server stopped before the primary save close boundary: {}", report());
            }
            try {
                release.get().whenComplete((ignored, failure) -> {
                    if (failure == null) finalRelease.complete(null);
                    else finalRelease.completeExceptionally(failure);
                });
            } catch (RuntimeException failure) {
                finalRelease.completeExceptionally(failure);
            }
        }
        return finalRelease.copy();
    }

    private void requireOwnerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Server stop requires the server thread");
    }
}
