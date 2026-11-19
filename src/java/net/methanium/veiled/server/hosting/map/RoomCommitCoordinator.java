package net.methanium.veiled.server.hosting.map;
import net.methanium.veiled.server.WaitingConfigurationCoordinator;

import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.WaitingConfig;

import net.methanium.veiled.hosting.catalogue.CatalogueException;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.presentation.MatchPacketSender;
import net.methanium.veiled.server.setup.*;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class RoomCommitCoordinator {
    final HostedRoomStateStore store;
    final WorldIoExecutor storage = new WorldIoExecutor("Veiled-Room-Storage", 16);
    InstalledPackageRegistry.Lease source;
    HostedRoomStateStore.Snapshot snapshot;
    HostedRoomStateStore.Snapshot uncertain;
    InstalledPackageRegistry.Lease uncertainSource;
    boolean busy;
    static final class PendingPersist {
        final HostedRoomStateStore.Snapshot next;
        final InstalledPackageRegistry.Lease candidate;
        final CompletableFuture<Void> completion = new CompletableFuture<>();
        CompletableFuture<HostedRoomStateStore.WriteResult> io;
        long retryAt;
        Throwable failure;
        PendingPersist(HostedRoomStateStore.Snapshot next, InstalledPackageRegistry.Lease candidate,
                CompletableFuture<HostedRoomStateStore.WriteResult> io) {
            this.next = next; this.candidate = candidate; this.io = io;
        }
    }
    PendingPersist pendingPersist;
    CompletableFuture<HostedRoomStateStore.Snapshot> verification;
    CompletableFuture<Void> verificationCompletion;

    private final java.util.function.Consumer<HostedRoomStateStore.Snapshot> adopt;
    private final Runnable advertise;
    private final Runnable uncertainNotice;
    private final java.util.function.BooleanSupplier closing;
    RoomCommitCoordinator(HostedRoomStateStore store, java.util.function.Consumer<HostedRoomStateStore.Snapshot> adopt,
            Runnable advertise, Runnable uncertainNotice, java.util.function.BooleanSupplier closing) {
        this.store = store; this.adopt = adopt; this.advertise = advertise;
        this.uncertainNotice = uncertainNotice; this.closing = closing;
    }
    CompletableFuture<Void> verifySnapshot() {
        if (busy || uncertain != null) throw VeiledOperationException.translated("error.veiled.setup.saving");
        busy = true;
        verification = storage.supply(store::load);
        verificationCompletion = new CompletableFuture<>();
        return verificationCompletion;
    }

    CompletableFuture<Void> persist(HostedRoomStateStore.Snapshot next, InstalledPackageRegistry.Lease candidate) {
        if (busy || uncertain != null) {
            if (candidate != null) candidate.close();
            return CompletableFuture.failedFuture(VeiledOperationException.translated("error.veiled.setup.saving"));
        }
        busy = true;
        var target = store;
        var write = storage.submit(() -> {
            var result = target.write(next);
            return result instanceof HostedRoomStateStore.WriteResult.Uncertain ? target.reconcile(next) : result;
        });
        if (!write.admitted()) {
            busy = false;
            if (candidate != null) candidate.close();
            return CompletableFuture.failedFuture(VeiledOperationException.translated("error.veiled.setup.saving"));
        }
        pendingPersist = new PendingPersist(next, candidate,
            write.workerFinished().thenCompose(ignored -> write.completion()));
        return pendingPersist.completion.copy();
    }

    void tickPersistence() {
        if (verification != null && verification.isDone()) {
            var read = verification; var completion = verificationCompletion;
            verification = null; verificationCompletion = null;
            try {
                if (!read.join().equals(snapshot)) throw new IllegalStateException("Room snapshot changed outside its authoritative writer");
                busy = false; completion.complete(null);
            } catch (RuntimeException failure) {
                uncertain = snapshot;
                pendingPersist = new PendingPersist(snapshot, null, null);
                pendingPersist.failure = failure;
                completion.completeExceptionally(failure);
            }
        }
        var pending = pendingPersist;
        if (pending == null) return;
        if (pending.io == null) {
            if (closing.getAsBoolean() || System.nanoTime() < pending.retryAt) return;
            var target = store;
            var next = pending.next;
            var retry = storage.submit(() -> target.reconcile(next));
            if (!retry.admitted()) { pending.retryAt = System.nanoTime() + 1_000_000_000L; return; }
            pending.io = retry.workerFinished().thenCompose(ignored -> retry.completion());
        }
        if (!pending.io.isDone()) return;
        HostedRoomStateStore.WriteResult result;
        try { result = pending.io.join(); }
        catch (RuntimeException failure) { retainUncertain(pending, failure); return; }
        pending.io = null;
        if (result instanceof HostedRoomStateStore.WriteResult.Committed committed
                && committed.commitId().equals(pending.next.commitId())) {
            var previous = source;
            snapshot = pending.next;
            if (pending.candidate != null) source = pending.candidate;
            uncertain = null; uncertainSource = null; pendingPersist = null; busy = false;
            adopt.accept(snapshot);
            // Complete the operation before fallible publication or old-lease cleanup.
            pending.completion.complete(null);
            try { advertise.run(); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.error("Committed selection advertisement will retry", failure); }
            if (pending.candidate != null && previous != null) {
                try { previous.close(); }
                catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.error("Previous selection lease release failed after commit", failure); }
            }
        } else if (result instanceof HostedRoomStateStore.WriteResult.NotCommitted failed && uncertain == null) {
            pendingPersist = null; busy = false;
            if (pending.candidate != null) pending.candidate.close();
            pending.completion.completeExceptionally(failed.cause());
        } else {
            retainUncertain(pending, result instanceof HostedRoomStateStore.WriteResult.Uncertain failed
                ? failed.cause() : new IllegalStateException("Commit identity mismatch"));
        }
    }

    private void retainUncertain(PendingPersist pending, Throwable failure) {
        uncertain = pending.next; uncertainSource = pending.candidate;
        pending.io = null; pending.failure = failure; pending.retryAt = System.nanoTime() + 1_000_000_000L;
        uncertainNotice.run();
        net.methanium.veiled.Veiled.LOGGER.warn("Room commit {} awaits reconciliation", pending.next.commitId(), failure);
    }
}
