package net.methanium.veiled.server.lobby;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.world.api.LobbyWorlds;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.mixin.persistence.MinecraftServerWorldAccess;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView.NextRestart;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView.SelectionAvailability;
import net.methanium.veiled.server.lobby.content.LobbyHostSnapshot;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyOwnership;
import net.methanium.veiled.server.lobby.selection.LobbySelectionCoordinator;
import net.methanium.veiled.server.lobby.selection.LobbySelectionChange;
import net.methanium.veiled.server.lobby.selection.LobbySelectionDocument;
import net.methanium.veiled.server.lobby.selection.LobbySelectionStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

public final class LobbyReleaseAdministration {
    private final Runnable requireWaiting;
    private final Consumer<ServerPlayer> requireNoMapPreview;
    private final Consumer<String> requireUnusedMapId;
    private final MapEditorWorldController editorWorlds;
    private final MapRepository maps;
    private final MapAdministrationService mapAdmin;
    private final MapStorageCoordinator mapStorage;
    private final MapSaveTransactionStore transactions;
    private final LobbyReleaseStore releases;
    private final LobbyWorlds worldHost;
    private final LobbySelectionStore selectionStore;
    private final LobbySelectionCoordinator selection;
    private final MinecraftServer server;
    private final boolean enrolled;

    public LobbyReleaseAdministration(Runnable requireWaiting, Consumer<ServerPlayer> requireNoMapPreview,
            Consumer<String> requireUnusedMapId, MapEditorWorldController editorWorlds, MapRepository maps,
            MapAdministrationService mapAdmin, MapStorageCoordinator mapStorage, MapSaveTransactionStore transactions,
            LobbyReleaseStore releases, LobbyWorlds worldHost, Path worldConfigPath, MinecraftServer server,
            Runnable selectionChanged) {
        this.requireWaiting = requireWaiting;
        this.requireNoMapPreview = requireNoMapPreview;
        this.requireUnusedMapId = requireUnusedMapId;
        this.editorWorlds = editorWorlds;
        this.maps = maps;
        this.mapAdmin = mapAdmin;
        this.mapStorage = mapStorage;
        this.transactions = transactions;
        this.releases = releases;
        this.worldHost = worldHost;
        this.server = server;
        selectionStore = new LobbySelectionStore(worldConfigPath);
        var startup = PrimaryLobbyBootstrap.startup(server);
        enrolled = startup.enrolled();
        selection = new LobbySelectionCoordinator(server, selectionStore, releases, mapStorage, requireWaiting,
            startup.config(), startup.applicable(), primary(), enrolled, selectionChanged);
    }

    public void createLobbyEditor(ServerPlayer editor, String mapId, double radius) {
        requireWaiting.run();
        requireNoMapPreview.accept(editor);
        requireUnusedMapId.accept(mapId);
        editorWorlds.createLobby(editor, mapId, radius);
    }

    public void forkLobbyEditor(ServerPlayer editor, String sourceId, String targetId) {
        requireWaiting.run();
        requireNoMapPreview.accept(editor);
        requireUnusedMapId.accept(targetId);
        editorWorlds.forkLobby(editor, sourceId, targetId);
    }

    public CompletableFuture<DurableWriteResult<LobbyReleaseCodec.Document>> sealLobbyRelease(
            String mapId, long revision, String releaseId) {
        requireWaiting.run();
        var definition = maps.require(mapId);
        if (definition.revision() != revision || definition.kind() != MapKind.LOBBY
                || mapAdmin.hasActiveSessionFor(mapId) || transactions.hasTransactionForMap(mapId))
            throw new IllegalStateException("Seal requires the exact committed lobby publication and a closed workspace");
        var host = LobbyHostSnapshot.captureForSealing(server);
        var operation = UUID.randomUUID();
        var reservation = mapStorage.reserve(mapId, definition.worldTemplateId());
        AutoCloseable pin;
        try {
            pin = worldHost.artifactPins().pin(definition.worldTemplateId(), definition.artifactRevision());
        } catch (RuntimeException | Error pinFailure) {
            ResourceCleanup.closeAfterFailure(reservation, pinFailure);
            throw pinFailure;
        }

        try {
            return mapStorage.submit(reservation, () -> releases.seals().prepare(releaseId, definition, host.contract(), host.content()))
                .thenComposeAsync(document -> {
                    requireWaiting.run();
                    host.requireUnchangedResources(server);
                    return mapStorage.submit(reservation, () -> releases.seals().publish(operation, document));
                }, server)
                .whenComplete((release, failure) -> {
                    try {
                        pin.close();
                    } catch (Exception warning) {
                        net.methanium.veiled.Veiled.LOGGER.warn("Could not release the lobby seal pin for {}", releaseId, warning);
                    } finally {
                        reservation.close();
                    }
                }).copy();
        } catch (RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(pin, failure);
            ResourceCleanup.closeAfterFailure(reservation, failure);
            throw failure;
        }
    }

    public CompletableFuture<DurableWriteResult<LobbyReleaseCodec.Document>> reconcileSeal(String releaseId, UUID operation) {
        return submitInventory(() -> releases.seals().reconcile(releaseId, operation));
    }

    public CompletableFuture<DurableWriteResult<AtomicDocumentStore.Snapshot<LobbySelectionDocument>>> selectLobbyRelease(String releaseId) {
        return changeSelection(new LobbySelectionChange.Select(releaseId));
    }

    public CompletableFuture<DurableWriteResult<AtomicDocumentStore.Snapshot<LobbySelectionDocument>>> changeSelection(
            LobbySelectionChange change) {
        requireStandalone();
        return selection.change(change);
    }

    public CompletableFuture<Void> observeSelection() { return selection.observe(); }

    public boolean hasObservedSelection() { return selection.observed(); }

    public long selectionRevision() { return selection.revision(); }

    public boolean requiresOfflineDecommission() { return enrolled; }

    private void requireStandalone() {
        if (net.methanium.veiled.server.hosting.HostedServerContexts.get(server) != null) {
            throw new IllegalStateException("Public lobby deployment selection requires a standalone server or world");
        }
    }

    public CompletableFuture<DurableWriteResult<AtomicDocumentStore.Snapshot<LobbySelectionDocument>>> reconcileSelection(UUID operation) {
        requireStandalone();
        return selection.reconcile(operation);
    }

    public LobbySelectionCoordinator.Status selectionStatus() { return selection.status(); }

    public NextRestart nextRestart() {
        var status = selection.status();
        var confirmed = status.confirmed();
        var availability = SelectionAvailability.AVAILABLE;
        if (status.unresolvedOperation().isPresent()) {
            availability = SelectionAvailability.RECONCILIATION_REQUIRED;
        } else if (!selection.observed()) {
            availability = SelectionAvailability.UNREAD;
        } else if (status.busy()) {
            availability = SelectionAvailability.BUSY;
        } else if (enrolled) {
            availability = SelectionAvailability.OFFLINE_DECOMMISSION_REQUIRED;
        }
        return new NextRestart(
            confirmed.enabled(), confirmed.release(), confirmed.stabilityMillis(), availability, status.unresolvedOperation(), selection.revision());
    }

    public LobbyReleaseInventory.Snapshot inventory() { return releases.inventory().snapshot(); }

    public java.util.Optional<UUID> unresolvedRetirement() { return releases.inventory().unresolvedOperation(); }

    public CompletableFuture<LobbyReleaseInventory.Snapshot> rebuildInventory() {
        return submitInventory(() -> releases.writeLocked(() -> releases.inventory().rebuild(new IoCancellation())));
    }

    public boolean storageBusy() { return mapStorage.busy(); }

    java.util.Set<LobbyReleaseIdentity> retainedDeployments() {
        var bootstrap = PrimaryLobbyBootstrap.find(server);
        return bootstrap == null ? java.util.Set.of() : bootstrap.retainedReleases();
    }

    boolean retentionComplete() { return worldHost.artifactPins().retentionComplete(); }

    boolean activelyPinned(LobbyReleaseIdentity identity) {
        return worldHost.artifactPins().activelyPinned(identity.templateId(), identity.artifactRevision());
    }

    public record HostInspection(PrimaryLobbyHostContract host, boolean compatible) {}

    public CompletableFuture<HostInspection> inspectRelease(String releaseId, String digest) {
        var host = LobbyHostSnapshot.capture(server);
        return submitInventory(() -> {
            var document = releases.readDocument(releaseId);
            if (!document.identity().releaseManifestSha256().equals(digest)) {
                throw new java.io.IOException("Release changed before inspection: " + releaseId);
            }
            String stem = releases.verifyAndReadStem(document.release(), new IoCancellation());
            try {
                PrimaryLobbyCompatibility.require(host.contract(), host.content(), document.release(), stem);
                return new HostInspection(host.contract(), true);
            } catch (PrimaryLobbyCompatibility.Rejected rejected) {
                net.methanium.veiled.Veiled.LOGGER.info("Lobby release {} is incompatible with the current host: {}", releaseId, rejected.problems());
                return new HostInspection(host.contract(), false);
            }
        }).thenApplyAsync(inspection -> {
            host.requireCurrent(server);
            return inspection;
        }, server);
    }

    public CompletableFuture<LobbyReleaseCodec.Document> inspectRelease(String releaseId) {
        return submitInventory(() -> {
            var document = releases.readDocument(releaseId);
            releases.verify(document.release());
            return document;
        });
    }

    public CompletableFuture<DurableWriteResult<LobbyReleaseInventory.RetiredRelease>> retire(
            String releaseId, String digest, long generation) {
        requireSettledSelection();
        var request = new LobbyReleaseInventory.RetireRequest(UUID.randomUUID(), releaseId, digest, generation);
        var bootstrap = PrimaryLobbyBootstrap.find(server);
        var primary = primary();
        return submitInventory(() -> {
            var roots = new HashSet<LobbyReleaseIdentity>();
            if (bootstrap != null) roots.addAll(bootstrap.retainedReleases());
            return releases.writeLocked(() -> {
                var config = selectionStore.readConfig();
                if (releaseId.equals(config.release())) throw new java.io.IOException("Release is selected for the next restart");
                config.pinnedIdentity().ifPresent(roots::add);
                return releases.inventory().retire(request, roots,
                    bootstrap == null ? !PrimaryLobbyOwnership.isEnrolled(primary) : bootstrap.pins().retentionComplete());
            });
        });
    }

    public CompletableFuture<DurableWriteResult<LobbyReleaseInventory.RetiredRelease>> reconcileRetirement(UUID operation) {
        return submitInventory(() -> releases.writeLocked(() -> releases.inventory().reconcile(operation, null)));
    }

    public CompletableFuture<LobbyManifestRecovery.Evidence> inspectRawManifest(UUID incident) {
        return submitInventory(() -> releases.writeLocked(() -> {
            var inventory = releases.inventory();
            return inventory.manifestRecovery().inspect(inventory.snapshot(), incident, new IoCancellation());
        }));
    }

    public CompletableFuture<DurableWriteResult<LobbyManifestRecovery.Quarantined>> quarantineManifest(
            UUID incident, String digest, long generation) {
        requireSettledSelection();
        var bootstrap = PrimaryLobbyBootstrap.find(server);
        var primary = primary();
        return submitInventory(() -> releases.writeLocked(() -> {
            var inventory = releases.inventory();
            inventory.readPending();
            if (inventory.unresolvedOperation().isPresent()) throw new java.io.IOException("Reconcile the pending release retirement first");
            if (bootstrap == null ? PrimaryLobbyOwnership.isEnrolled(primary) : !bootstrap.deploymentRetentionComplete()) {
                throw new java.io.IOException("Deployment references must be verified before quarantining a manifest");
            }
            var config = selectionStore.readConfig();
            var cancellation = new IoCancellation();
            var recovery = inventory.manifestRecovery();
            var evidence = recovery.inspect(inventory.snapshot(), incident, cancellation);
            if (!evidence.sha256().equals(digest) || evidence.inventoryGeneration() != generation) {
                throw new java.io.IOException("Manifest quarantine review is stale");
            }
            String name = evidence.basename();
            String id = name.substring(0, name.length() - ".json".length());
            if (id.equals(config.release()) || config.pinnedIdentity().filter(identity -> id.equals(identity.releaseId())).isPresent()
                    || bootstrap != null && bootstrap.retainedReleases().stream().anyMatch(held -> id.equals(held.releaseId()))) {
                throw new java.io.IOException("Manifest is selected or retained by the primary lobby deployment");
            }
            var result = recovery.quarantine(new LobbyManifestRecovery.QuarantineRequest(UUID.randomUUID(), evidence), cancellation);
            inventory.rebuild(cancellation);
            return result;
        }));
    }

    public CompletableFuture<DurableWriteResult<LobbyManifestRecovery.Quarantined>> reconcileManifestQuarantine(UUID operation) {
        requireWaiting.run();
        return submitInventory(() -> releases.writeLocked(() -> {
            var inventory = releases.inventory();
            var cancellation = new IoCancellation();
            var result = inventory.manifestRecovery().reconcile(operation, null, cancellation);
            inventory.rebuild(cancellation);
            return result;
        }));
    }

    private void requireSettledSelection() {
        requireWaiting.run();
        var status = selection.status();
        if (status.busy() || status.unresolvedOperation().isPresent()) {
            throw new IllegalStateException("Lobby restart selection is unsettled");
        }
    }

    private Path primary() {
        return ((MinecraftServerWorldAccess) server).veiled$storageAccess().getDimensionPath(Level.OVERWORLD)
            .toAbsolutePath().normalize();
    }

    private <T> CompletableFuture<T> submitInventory(java.util.concurrent.Callable<T> operation) {
        var reservation = mapStorage.reserve();
        try {
            return mapStorage.submit(reservation, operation)
                .whenComplete((result, failure) -> reservation.close()).copy();
        } catch (RuntimeException | Error submissionFailure) {
            ResourceCleanup.closeAfterFailure(reservation, submissionFailure);
            throw submissionFailure;
        }
    }
}
