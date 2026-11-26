package net.methanium.veiled.server.lobby.selection;

import net.methanium.veiled.config.model.LobbyStability;

import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyOwnership;
import net.methanium.veiled.server.lobby.content.LobbyHostSnapshot;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.PrimaryLobbyCompatibility;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;

public final class LobbySelectionCoordinator {
    public enum ChangeKind { SELECT, DISABLE, CLEAR_TARGET, UPDATE_STABILITY }

    public record OperationView(UUID operationId, ChangeKind kind, Optional<String> requestedRelease) {
        public OperationView {
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(requestedRelease);
            if ((kind == ChangeKind.SELECT) != requestedRelease.isPresent()) {
                throw new IllegalArgumentException("Invalid lobby selection operation");
            }
        }

        static OperationView of(LobbySelectionChange change) {
            var id = UUID.randomUUID();
            return switch (change) {
                case LobbySelectionChange.Select select -> new OperationView(id, ChangeKind.SELECT, Optional.of(select.releaseId()));
                case LobbySelectionChange.Disable ignored -> new OperationView(id, ChangeKind.DISABLE, Optional.empty());
                case LobbySelectionChange.ClearTarget ignored -> new OperationView(id, ChangeKind.CLEAR_TARGET, Optional.empty());
                case LobbySelectionChange.UpdateStability ignored -> new OperationView(id, ChangeKind.UPDATE_STABILITY, Optional.empty());
            };
        }
    }

    public record SelectionView(boolean enabled, Optional<String> release, long stabilityMillis) {
        public SelectionView {
            Objects.requireNonNull(release);
            LobbyStability.require(stabilityMillis);
            if (enabled && release.isEmpty()) throw new IllegalArgumentException("Enabled deployment needs a target");
        }
    }

    public record Status(SelectionView confirmed, Optional<OperationView> pending, Optional<UUID> unresolvedOperation, boolean busy) {
        public Status {
            Objects.requireNonNull(confirmed);
            Objects.requireNonNull(pending);
            Objects.requireNonNull(unresolvedOperation);
            if (pending.isPresent() != (busy || unresolvedOperation.isPresent())
                    || unresolvedOperation.filter(id -> !id.equals(pending.orElseThrow().operationId())).isPresent()) {
                throw new IllegalArgumentException("Invalid lobby selection status");
            }
        }
    }

    private record UnresolvedWrite(OperationView operation, AtomicDocumentStore.Attempt<LobbySelectionDocument> attempt) {}

    private final MinecraftServer server;
    private final LobbySelectionStore store;
    private final LobbyReleaseStore releases;
    private final MapStorageCoordinator storage;
    private final Runnable requireWaiting;
    private final Runnable statusChanged;
    private PublicLobbyConfig confirmed;
    private boolean selectionLoaded;
    private boolean selectionObserved;
    private final Path primary;
    private final boolean enrolledAtStartup;
    private UnresolvedWrite unresolved;
    private OperationView active;
    private long revision;

    public LobbySelectionCoordinator(MinecraftServer server, LobbySelectionStore store, LobbyReleaseStore releases,
            MapStorageCoordinator storage, Runnable requireWaiting, PublicLobbyConfig initial, boolean selectionLoaded,
            Path primary, boolean enrolledAtStartup, Runnable statusChanged) {
        this.server = server;
        this.store = store;
        this.releases = releases;
        this.storage = storage;
        this.requireWaiting = requireWaiting;
        confirmed = initial;
        this.selectionLoaded = selectionLoaded;
        selectionObserved = selectionLoaded;
        this.primary = primary;
        this.enrolledAtStartup = enrolledAtStartup;
        this.statusChanged = statusChanged;
    }

    public long revision() { return revision; }

    public boolean observed() { return selectionObserved; }

    public CompletableFuture<Void> observe() {
        requireOwner();
        if (selectionObserved) return CompletableFuture.completedFuture(null);
        if (active != null) throw new IllegalStateException("Lobby restart selection is busy");
        return submit(store::readConfig).thenAcceptAsync(config -> {
            if (!selectionObserved && active == null) {
                confirmed = config;
                selectionObserved = true;
                revision++;
                statusChanged.run();
            }
        }, server).copy();
    }

    public Status status() {
        var state = LobbySelectionState.from(confirmed);
        var view = new SelectionView(state.enabled(), state.target().map(LobbySelectionDocument.Target::releaseId), state.stabilityMillis());
        var pending = active != null ? active : unresolved == null ? null : unresolved.operation();
        return new Status(view, Optional.ofNullable(pending),
            Optional.ofNullable(unresolved).map(write -> write.operation().operationId()), active != null);
    }

    public CompletableFuture<DurableWriteResult<AtomicDocumentStore.Snapshot<LobbySelectionDocument>>> change(LobbySelectionChange change) {
        requireOwner();
        if (active != null) throw new IllegalStateException("Lobby restart selection is busy");
        if (unresolved != null) throw new IllegalStateException("Reconcile the unresolved lobby restart selection first");
        requireWaiting.run();
        requireEnrollmentAllows(change, enrolledAtStartup);

        var select = change instanceof LobbySelectionChange.Select target ? target : null;
        var host = select == null ? null : LobbyHostSnapshot.capture(server);
        var operation = OperationView.of(change);
        var knownPrior = selectionLoaded ? confirmed : null;
        var assessment = admit(operation, () -> {
            requireCurrentEnrollmentAllows(change);
            LobbyReleaseCodec.Document document = null;
            if (select != null) {
                document = releases.readDocument(select.releaseId());
                if (select.expectedDigest().isPresent() && !select.expectedDigest().orElseThrow().equals(document.identity().releaseManifestSha256())) {
                    throw new IOException("Release changed before restart selection: " + select.releaseId());
                }
                String stem = releases.verifyAndReadStem(document.release(), new IoCancellation());
                PrimaryLobbyCompatibility.require(host.contract(), host.content(), document.release(), stem);
            }
            var prior = knownPrior == null ? store.loadOrImport(releases) : knownPrior;
            return new Assessment(Optional.ofNullable(document), prior);
        });
        return assessment.thenComposeAsync(accepted -> {
            requireWaiting.run();
            if (host != null) host.requireCurrent(server);

            if (!confirmed.equals(accepted.prior())) revision++;
            confirmed = accepted.prior();
            selectionLoaded = true;
            selectionObserved = true;
            var desired = LobbySelectionState.from(confirmed).apply(change, accepted.document().map(LobbyReleaseCodec.Document::identity));
            try {
                var attempt = store.prepare(operation.operationId(), desired, confirmed);
                return submit(() -> {
                    requireCurrentEnrollmentAllows(change);
                    if (accepted.document().isPresent()) {
                        return releases.withCurrentDocument(accepted.document().orElseThrow(), () -> new Outcome(attempt, store.write(attempt)));
                    }
                    return new Outcome(attempt, store.write(attempt));
                });
            } catch (IOException invalidAttempt) {
                return CompletableFuture.<Outcome>failedFuture(invalidAttempt);
            }
        }, server).whenCompleteAsync((result, failure) -> complete(result, failure), server)
            .thenApply(Outcome::result).copy();
    }

    private void requireCurrentEnrollmentAllows(LobbySelectionChange change) throws IOException {
        if (disables(change)) {
            requireEnrollmentAllows(change, PrimaryLobbyOwnership.enrollment(primary) == PrimaryLobbyOwnership.Enrollment.ENROLLED);
        }
    }

    private static boolean disables(LobbySelectionChange change) {
        return change instanceof LobbySelectionChange.Disable || change instanceof LobbySelectionChange.ClearTarget;
    }

    static void requireEnrollmentAllows(LobbySelectionChange change, boolean enrolled) {
        if (enrolled && disables(change)) {
            throw VeiledOperationException.translated("error.veiled.lobby.offline_decommission_required");
        }
    }

    public CompletableFuture<DurableWriteResult<AtomicDocumentStore.Snapshot<LobbySelectionDocument>>> reconcile(UUID operationId) {
        requireOwner();
        var retained = unresolved;
        if (retained == null || !retained.operation().operationId().equals(operationId)) {
            throw new IllegalArgumentException("Unknown restart selection operation");
        }
        if (active != null) throw new IllegalStateException("Lobby restart selection is busy");
        requireWaiting.run();
        var work = admit(retained.operation(), () -> new Outcome(retained.attempt(), store.reconcile(retained.attempt())));
        return work.whenCompleteAsync((result, failure) -> complete(result, failure), server)
            .thenApply(Outcome::result).copy();
    }

    private <T> CompletableFuture<T> admit(OperationView operation, Callable<T> action) {
        active = operation;
        try {
            statusChanged.run();
            return submit(action);
        } catch (RuntimeException | Error failure) {
            finish();
            throw failure;
        }
    }

    private <T> CompletableFuture<T> submit(Callable<T> action) {
        var reservation = storage.reserve();
        try {
            return storage.submit(reservation, action).whenComplete((result, failure) -> reservation.close());
        } catch (RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(reservation, failure);
            throw failure;
        }
    }

    private record Assessment(Optional<LobbyReleaseCodec.Document> document, PublicLobbyConfig prior) {}

    private record Outcome(AtomicDocumentStore.Attempt<LobbySelectionDocument> attempt,
            DurableWriteResult<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> result) {}

    private void complete(Outcome outcome, Throwable failure) {
        requireOwner();
        if (failure == null) {
            switch (outcome.result()) {
                case DurableWriteResult.Committed<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> committed -> {
                    confirmed = LobbySelectionStore.config(committed.value());
                    revision++;
                    unresolved = null;
                }
                case DurableWriteResult.NotCommitted<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> ignored ->
                    unresolved = null;
                case DurableWriteResult.Unresolved<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> ignored ->
                    unresolved = new UnresolvedWrite(active, outcome.attempt());
            }
        }
        finish();
    }

    private void finish() {
        active = null;
        statusChanged.run();
    }

    private void requireOwner() {
        if (!server.isSameThread()) throw new IllegalStateException("Lobby restart selection requires the server thread");
    }
}
