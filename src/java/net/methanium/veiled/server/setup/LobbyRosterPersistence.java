package net.methanium.veiled.server.setup;

import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

public final class LobbyRosterPersistence {
    private static final int RETRY_TICKS = 100;

    private final MinecraftServer server;
    private final LobbyRosterDocumentStore store;
    private final Consumer<LobbyRosterDocument> adopt;
    private final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Roster-Storage", 1);
    private LobbyRosterDocument committed;
    private Pending pending;
    private boolean closing;

    private static final class Pending {
        final LobbyRosterDocument candidate;
        final CompletableFuture<Void> completion = new CompletableFuture<>();
        CompletableFuture<LobbyRosterDocumentStore.WriteResult> io;
        long retryAt;
        Throwable uncertainty;

        Pending(LobbyRosterDocument candidate, CompletableFuture<LobbyRosterDocumentStore.WriteResult> io) {
            this.candidate = candidate;
            this.io = io;
        }
    }

    public LobbyRosterPersistence(MinecraftServer server, LobbyRosterDocumentStore.Opened opened,
            Consumer<LobbyRosterDocument> adopt) {
        this.server = server;
        this.store = opened.store();
        this.committed = opened.committed();
        this.adopt = adopt;
    }

    public long revision() {
        return committed.preferenceRevision();
    }

    public boolean blocksStart() {
        return pending != null;
    }

    public CompletableFuture<Void> submit(UUID player, String name, JoinState state, UUID operation, String digest,
            long expectedRevision) {
        requireServerThread();
        if (closing || pending != null) throw VeiledOperationException.translated("error.veiled.setup.saving");
        if (expectedRevision != committed.preferenceRevision()) {
            throw VeiledOperationException.translated("error.veiled.setup.conflict");
        }
        var entries = new ArrayList<>(committed.preferences());
        var existing = entries.stream().filter(entry -> entry.playerId().equals(player)).findFirst().orElse(null);
        if (state == (existing == null ? JoinState.UNDECIDED : existing.state())) {
            return CompletableFuture.completedFuture(null);
        }
        entries.remove(existing);
        if (state != JoinState.UNDECIDED) entries.add(new WaitingRoster.Entry(player, name, state));
        var candidate = new LobbyRosterDocument(UUID.randomUUID(), Math.incrementExact(expectedRevision), operation,
            digest, entries);
        var prior = committed;
        var submission = worker.submit(() -> store.write(prior, candidate));
        if (!submission.admitted()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        pending = new Pending(candidate, submission.workerFinished().thenCompose(ignored -> submission.completion()));
        return pending.completion;
    }

    public boolean uncertain() {
        return pending != null && pending.uncertainty != null;
    }

    public void tick(long tick) {
        requireServerThread();
        var current = pending;
        if (current == null) return;
        if (current.io == null && !closing && tick >= current.retryAt) {
            var prior = committed;
            var retry = worker.submit(() -> store.reconcile(prior, current.candidate));
            if (retry.admitted()) current.io = retry.workerFinished().thenCompose(ignored -> retry.completion());
            else current.retryAt = tick + RETRY_TICKS;
        }
        if (current.io == null || !current.io.isDone()) return;
        var io = current.io;
        current.io = null;
        LobbyRosterDocumentStore.WriteResult result;
        boolean accepted;
        try {
            result = io.join();
            accepted = result instanceof LobbyRosterDocumentStore.WriteResult.Committed success
                && success.commitId().equals(current.candidate.commitId());
            if (accepted) adopt.accept(current.candidate);
        } catch (RuntimeException failure) {
            retainUncertain(current, tick, failure);
            return;
        }

        if (accepted) {
            committed = current.candidate;
            pending = null;
            current.completion.complete(null);
        } else if (result instanceof LobbyRosterDocumentStore.WriteResult.NotCommitted rejected && current.uncertainty == null) {
            reject(current, rejected.cause());
        } else if (result instanceof LobbyRosterDocumentStore.WriteResult.PriorRetained prior
                && prior.commitId().equals(committed.commitId()) && current.uncertainty != null) {
            reject(current, new java.io.IOException("The prior roster remained committed", current.uncertainty));
        } else {
            retainUncertain(current, tick, result instanceof LobbyRosterDocumentStore.WriteResult.Uncertain uncertain
                ? uncertain.cause() : new IllegalStateException("Roster write returned an unexpected commit identity"));
        }
    }

    private void reject(Pending current, Throwable failure) {
        pending = null;
        current.completion.completeExceptionally(failure);
    }

    private void retainUncertain(Pending current, long tick, Throwable failure) {
        if (current.uncertainty == null) {
            net.methanium.veiled.Veiled.LOGGER.error("Roster preference write requires reconciliation; match start is blocked", failure);
        }
        current.uncertainty = failure;
        current.retryAt = tick + RETRY_TICKS;
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Roster publication requires the server thread");
    }

    private WorldIoExecutor.Submission<Void> closeJob;

    public CompletableFuture<Void> beginClose(CompletableFuture<Void> knownPlayerWrites) {
        requireServerThread();
        if (closeJob == null) {
            closing = true;
            closeJob = worker.submit(() -> {
                knownPlayerWrites.join();
                store.close();
                return null;
            });
            worker.drain();
        }
        return closeJob.workerFinished();
    }

    public void finishClose() {
        requireServerThread();
        tick(server.getTickCount());
        UnresolvedPreferenceException unresolved = null;
        if (pending != null) {
            unresolved = new UnresolvedPreferenceException(pending.uncertainty);
            pending.completion.completeExceptionally(unresolved);
        }
        try {
            closeJob.completion().join();
        } catch (RuntimeException failure) {
            if (unresolved == null) throw new IllegalStateException("Could not release roster storage", failure);
            unresolved.addSuppressed(failure);
        }
        if (unresolved != null) throw new IllegalStateException("Roster preferences require recovery after shutdown", unresolved);
    }

    public static final class UnresolvedPreferenceException extends java.io.IOException {
        public UnresolvedPreferenceException(Throwable cause) {
            super("Roster preference result remains unresolved at shutdown", cause);
        }
    }
}
