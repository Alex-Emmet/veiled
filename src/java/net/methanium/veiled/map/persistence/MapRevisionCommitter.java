package net.methanium.veiled.map.persistence;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.publication.PublicationCheckpoint;
import net.methanium.veiled.map.publication.PublicationFaultInjector;
import net.methanium.veiled.map.publication.PublicationProfile;
import net.methanium.veiled.map.publication.PublicationRequirements;
import net.methanium.veiled.map.publication.PublishedMapArtifacts;
import net.methanium.veiled.map.runtime.RuntimeMap;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.api.PublicationWorlds;

public final class MapRevisionCommitter {
    private final PublicationWorlds worlds;
    private final MapStorageCoordinator storage;
    private final net.methanium.veiled.map.publication.ReservedPublicationRecovery reconcile;
    public record MetadataCommit(Runnable validateOnServer, java.util.concurrent.Callable<MapRepository.PersistedDefinition> persistOnStorage,
            java.util.function.Consumer<MapRepository.PersistedDefinition> installOnServer) {
        public MetadataCommit {
            java.util.Objects.requireNonNull(validateOnServer);
            java.util.Objects.requireNonNull(persistOnStorage);
            java.util.Objects.requireNonNull(installOnServer);
        }
    }
    private final MapSaveTransactionStore transactions;
    private final net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acoustics;
    private final java.util.concurrent.Executor server;
    private final PublicationFaultInjector faults;
    private final java.util.Map<String, MapDefinition> recoveryRequired = new java.util.HashMap<>();

    public MapRevisionCommitter(PublicationWorlds worlds, net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acoustics,
            MapSaveTransactionStore transactions, MapStorageCoordinator storage, java.util.concurrent.Executor server,
            net.methanium.veiled.map.publication.ReservedPublicationRecovery reconcile, PublicationFaultInjector faults) {
        this.worlds = java.util.Objects.requireNonNull(worlds);
        this.acoustics = java.util.Objects.requireNonNull(acoustics);
        this.transactions = java.util.Objects.requireNonNull(transactions);
        this.storage = java.util.Objects.requireNonNull(storage);
        this.server = java.util.Objects.requireNonNull(server);
        this.reconcile = java.util.Objects.requireNonNull(reconcile);
        this.faults = java.util.Objects.requireNonNull(faults);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationRecoveryEvidence> recover(
            MapDefinition definition, net.methanium.veiled.map.publication.PublicationOutcome retained) {
        var reservation = storage.reserve(definition.id(), definition.worldTemplateId());
        java.util.concurrent.CompletableFuture<Boolean> attempt;
        try { attempt = reconcile.reconcile(reservation, definition.id()); }
        catch (RuntimeException failure) { attempt = java.util.concurrent.CompletableFuture.failedFuture(failure); }
        return attempt.handleAsync((recovered, failure) -> {
            if (failure != null || !Boolean.TRUE.equals(recovered)) throw new java.util.concurrent.CompletionException(
                failure != null ? failure : new IllegalStateException("Publication recovery remains incomplete"));
            var evidence = reconcile.evidence(definition);
            if (evidence.receipt() == null && !evidence.verifiedNotCommitted()) {
                if (retained instanceof net.methanium.veiled.map.publication.PublicationOutcome.Committed committed)
                    evidence = new net.methanium.veiled.map.publication.PublicationRecoveryEvidence(committed.receipt(), false, true);
                else if (retained instanceof net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted)
                    evidence = new net.methanium.veiled.map.publication.PublicationRecoveryEvidence(null, true, true);
            }
            if (!evidence.finalized()
                    || retained instanceof net.methanium.veiled.map.publication.PublicationOutcome.Committed committed
                        && !committed.receipt().equals(evidence.receipt())
                    || retained instanceof net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted
                        && !evidence.verifiedNotCommitted())
                throw new java.util.concurrent.CompletionException(new IllegalStateException("Publication recovery evidence is incomplete or inconsistent"));
            recoveryRequired.remove(definition.id(), definition);
            return evidence;
        }, server).whenCompleteAsync((ignored, failure) -> reservation.close(), server);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology, MetadataCommit mapCommit) {
        return commitPublishedAsync(runtime, definition, topology, mapCommit, net.methanium.veiled.map.publication.PublicationProgress.NONE);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology, MetadataCommit mapCommit,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        java.util.Objects.requireNonNull(topology);
        try {
            return commitAsync(MapSaveTransaction.SaveKind.PUBLISHED, runtime, definition, topology, null, mapCommit, progress)
                .whenComplete((ignored, failure) -> discardStagedArtifacts(topology));
        } catch (RuntimeException | Error failure) {
            discardStagedArtifacts(topology);
            throw failure;
        }
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            PublishedMapArtifacts artifacts, MetadataCommit mapCommit) {
        return commitPublishedAsync(runtime, definition, artifacts.acoustics().withNavigation(artifacts.navigation()), mapCommit);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitDraftAsync(RuntimeMap runtime, MapDefinition definition, MetadataCommit mapCommit) {
        return commitDraftAsync(runtime, definition, mapCommit, net.methanium.veiled.map.publication.PublicationProgress.NONE);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitDraftAsync(RuntimeMap runtime, MapDefinition definition,
            MetadataCommit mapCommit, net.methanium.veiled.map.publication.PublicationProgress progress) {
        return commitAsync(MapSaveTransaction.SaveKind.DRAFT, runtime, definition, null, null, mapCommit, progress);
    }

    public boolean hasReadableNavigation(MapDefinition definition) {
        return acoustics.navigationArtifacts().hasSupportedFormat(definition.worldTemplateId(), definition.artifactRevision(),
            definition.paths().hasAuthoredIntent());
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitMetadataAsync(MapDefinition definition, MapDefinition previous,
            MapSaveTransaction.SaveKind kind, MetadataCommit mapCommit) {
        return commitMetadataAsync(definition, previous, kind, mapCommit, net.methanium.veiled.map.publication.PublicationProgress.NONE);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitMetadataAsync(MapDefinition definition, MapDefinition previous,
            MapSaveTransaction.SaveKind kind, MetadataCommit mapCommit, net.methanium.veiled.map.publication.PublicationProgress progress) {
        if (definition.artifactRevision() >= definition.revision()) throw new IllegalArgumentException("Metadata save must reuse an earlier artifact revision");
        return commitAsync(kind, null, definition, null, previous, mapCommit, progress);
    }

    private java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitAsync(MapSaveTransaction.SaveKind kind, RuntimeMap runtime,
            MapDefinition definition, net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology,
            MapDefinition previous, MetadataCommit mapCommit,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        var blocked = recoveryRequired.get(definition.id());
        if (blocked != null) {
            if (reconcile.evidence(blocked).finalized()) recoveryRequired.remove(definition.id());
            else return java.util.concurrent.CompletableFuture.completedFuture(new net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted(
                definition, net.methanium.veiled.map.publication.PublicationOutcome.Finalization.RECOVERY_REQUIRED,
                new MapStorageException(MapStorageException.Kind.RECONCILIATION_REQUIRED, definition.id(), null)));
        }
        net.methanium.veiled.map.publication.PublicationProgress safeProgress = phase -> {
            try { progress.entered(phase); }
            catch (RuntimeException failure) { Veiled.LOGGER.warn("Publication progress listener failed", failure); }
        };
        long publicationStarted = System.nanoTime(), publicationUnixMillis = System.currentTimeMillis();
        var publicationIdentity = net.methanium.veiled.debug.performance.ObservedOperationIdentity.root();
        var durableReceipt = new java.util.concurrent.atomic.AtomicReference<MapRepository.PersistedDefinition>();
        var metadataStarted = new java.util.concurrent.atomic.AtomicBoolean();
        var publicationStorageAvailable = new java.util.concurrent.atomic.AtomicBoolean();
        boolean metadataOnly = definition.artifactRevision() != definition.revision();
        if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly) {
            PublicationProfile.forKind(definition.kind()).requirements(topology != null && topology.hasNavigationOutput());
            var input = NavigationValidationInput.from(definition);
            var staged = topology == null ? null : topology.stagedNavigation();
            if (staged == null ? input.hasPaths() : !staged.matches(definition.artifactRevision(), input))
                throw new IllegalArgumentException("Navigation compilation does not match the published definition");
        }
        var reservation = storage.reserve(definition.id(), definition.worldTemplateId());
        boolean published = kind == MapSaveTransaction.SaveKind.PUBLISHED;
        boolean lobbyPublication = published && definition.kind() == MapKind.LOBBY;
        boolean navigationRequired = topology != null && topology.hasNavigationOutput() || lobbyPublication || published && definition.paths().hasAuthoredIntent();
        var tx = new MapSaveTransaction(definition.id(), definition.worldTemplateId(), definition.revision(), definition, kind,
            MapSaveTransaction.Stage.PREPARED, navigationRequired,
            new PublicationRequirements(published, navigationRequired, published && (!metadataOnly || lobbyPublication)))
            .withPublicationId(reservation.id());
        var acousticReceipt = new java.util.concurrent.atomic.AtomicReference<AcousticValidationReceipt>();
        safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.PREPARING_TRANSACTION);
        var reused = published && metadataOnly
            ? worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> {
                if (!definition.sameGeometryAs(previous) || previous.artifactRevision() != definition.artifactRevision())
                    throw new IllegalStateException("Reused artifacts do not match the published definition");
                var cancellation = new IoCancellation();
                var receipt = acoustics.validate(tx.acousticBinding(), cancellation);
                if (receipt.requiresMatchTemplate() && !worlds.hasRuntimeTemplate(definition))
                    throw new IllegalStateException("Published match template is unavailable");
                if (receipt.requiresNavigation() || navigationRequired) {
                    acoustics.navigationArtifacts().validate(definition.worldTemplateId(), definition.artifactRevision(),
                        NavigationValidationInput.from(definition), cancellation::check);
                }
                acousticReceipt.set(receipt);
                return null;
            }) : java.util.concurrent.CompletableFuture.completedFuture(null);
        var workflow = reused.thenCompose(nothing -> storage.submit(reservation, () -> {
            transactions.requireDurablePublication();
            publicationStorageAvailable.set(true);
            if (transactions.hasTransactionForMap(definition.id())) throw new IllegalStateException("Map has an unresolved save transaction: " + definition.id());
            transactions.write(tx); faults.after(PublicationCheckpoint.TRANSACTION_PREPARED); return null;
        })).thenComposeAsync(ignored -> metadataOnly ? java.util.concurrent.CompletableFuture.completedFuture(null)
            : publishWorld(runtime, definition, safeProgress), server).thenCompose(ignored -> storage.submit(reservation, () -> {
                transactions.write(tx.withStage(MapSaveTransaction.Stage.TEMPLATE_PUBLISHED));
                faults.after(PublicationCheckpoint.TEMPLATE_PUBLISHED); return null;
            })).thenComposeAsync(ignored -> {
            if (kind != MapSaveTransaction.SaveKind.PUBLISHED || metadataOnly) return java.util.concurrent.CompletableFuture.completedFuture(null);
            safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.PREPARING_TEMPLATE);
            var matchTemplate = worlds.publishMatchTemplateAsync(definition, topology);
            return matchTemplate.thenComposeAsync(nothing -> {
                safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.WRITING_ACOUSTICS);
                return worlds.submitArtifact(
                net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_WRITE, () -> {
                acousticReceipt.set(acoustics.publishValidated(tx.acousticBinding(), topology.requiringMatchTemplate(), new IoCancellation()));
                return null;
            });
            }, server);
        }, server).thenCompose(ignored -> storage.submit(reservation, () -> {
            if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                transactions.write(tx.withAcousticReceipt(acousticReceipt.get()).withStage(MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED));
                faults.after(PublicationCheckpoint.ACOUSTICS_PUBLISHED);
            }
            return null;
        })).thenComposeAsync(ignored -> {
            if (topology == null || !topology.hasNavigationOutput()) return java.util.concurrent.CompletableFuture.completedFuture(null);
            safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.WRITING_NAVIGATION);
            return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.NAVIGATION_ARTIFACT_WRITE, () -> {
                var navigation = acoustics.navigationArtifacts();
                long bytes = topology.stagedNavigation() == null
                    ? navigation.save(definition.worldTemplateId(), definition.artifactRevision(), topology.navigation())
                    : navigation.save(definition.worldTemplateId(), definition.artifactRevision(), topology.stagedNavigation());
                navigation.validate(definition.worldTemplateId(), definition.artifactRevision(),
                    NavigationValidationInput.from(definition), new IoCancellation()::check);
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.navigationArtifactBytes(definition.id(), definition.revision(), bytes);
                return null;
            });
        }, server).thenCompose(ignored -> storage.submit(reservation, () -> {
            if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                if (topology != null && topology.hasNavigationOutput())
                    transactions.write(tx.withAcousticReceipt(acousticReceipt.get()).withStage(MapSaveTransaction.Stage.NAVIGATION_PUBLISHED));
                faults.after(PublicationCheckpoint.NAVIGATION_PUBLISHED);
            }
            return null;
        })).thenComposeAsync(ignored -> {
            mapCommit.validateOnServer().run();
            safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COMMITTING);
            return storage.submit(reservation, () -> {
                if (published) {
                    var receipt = acousticReceipt.get();
                    receipt.requireBinding(tx.acousticBinding());
                    acoustics.verifyPublishedBytes(receipt, new IoCancellation());
                }
                metadataStarted.set(true);
                var receipt = java.util.Objects.requireNonNull(mapCommit.persistOnStorage().call(), "Metadata persistence returned no receipt");
                durableReceipt.set(receipt);
                faults.after(PublicationCheckpoint.MAP_METADATA_COMMITTED);
                return receipt;
            }).thenAcceptAsync(mapCommit.installOnServer(), server);
        }, server).thenRunAsync(() -> {
            safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.FINALIZING);
            if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly) worlds.publishCompiledAcoustics(definition, topology.requiringMatchTemplate());
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.publicationFinished(definition.id(), definition.revision(),
                publicationUnixMillis, System.nanoTime() - publicationStarted, publicationIdentity,
                net.methanium.veiled.debug.performance.StartupOutcome.COMPLETED);
        }, server).thenCompose(ignored -> storage.submit(reservation, () -> {
            transactions.delete(definition.id()); faults.after(PublicationCheckpoint.TRANSACTION_REMOVED); return null;
        })).handleAsync((ignored, failure) -> {
            if (failure == null) return java.util.concurrent.CompletableFuture.<net.methanium.veiled.map.publication.PublicationOutcome>completedFuture(
                new net.methanium.veiled.map.publication.PublicationOutcome.Committed(durableReceipt.get(),
                    net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE, java.util.List.of()));
            if (!publicationStorageAvailable.get()) {
                return java.util.concurrent.CompletableFuture.<net.methanium.veiled.map.publication.PublicationOutcome>completedFuture(
                    new net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted(definition,
                        net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE, failure));
            }
            safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.RECONCILING);
            java.util.concurrent.CompletableFuture<Boolean> recovery;
            try { recovery = reconcile.reconcile(reservation, definition.id()); }
            catch (RuntimeException recoveryFailure) { recovery = java.util.concurrent.CompletableFuture.failedFuture(recoveryFailure); }
            return recovery.<net.methanium.veiled.map.publication.PublicationOutcome>handleAsync((nothing, recoveryFailure) -> {
                if (recoveryFailure != null && recoveryFailure != failure) failure.addSuppressed(recoveryFailure);
                var evidence = reconcile.evidence(definition);
                var receipt = durableReceipt.get() == null ? evidence.receipt() : durableReceipt.get();
                boolean recovered = recoveryFailure == null && Boolean.TRUE.equals(nothing);
                if (receipt != null) {
                    try { mapCommit.installOnServer().accept(receipt); }
                    catch (RuntimeException installationFailure) {
                        recovered = false;
                        if (installationFailure != failure) failure.addSuppressed(installationFailure);
                    }
                    if (!recovered) recoveryRequired.put(definition.id(), definition);
                    return new net.methanium.veiled.map.publication.PublicationOutcome.Committed(receipt,
                        recovered ? net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE
                            : net.methanium.veiled.map.publication.PublicationOutcome.Finalization.RECOVERY_REQUIRED, java.util.List.of(failure));
                }
                if (!metadataStarted.get() || evidence.verifiedNotCommitted()) {
                    if (!recovered) recoveryRequired.put(definition.id(), definition);
                    return new net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted(definition,
                        recovered ? net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE
                            : net.methanium.veiled.map.publication.PublicationOutcome.Finalization.RECOVERY_REQUIRED, failure);
                }
                recoveryRequired.put(definition.id(), definition);
                return new net.methanium.veiled.map.publication.PublicationOutcome.Unresolved(definition, failure);
            }, server);
        }, server).thenCompose(result -> result).whenCompleteAsync((ignored, failure) -> reservation.close(), server);
        return workflow.copy();
    }

    public static void discardStagedArtifacts(net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology) {
        if (topology == null) return;
        if (topology.stagedNavigation() != null) {
            try { topology.stagedNavigation().close(); }
            catch (java.io.IOException failure) { Veiled.LOGGER.warn("Could not remove uncommitted navigation staging", failure); }
        }
        if (topology.stagedAcoustics() != null) {
            try { topology.close(); }
            catch (java.io.IOException failure) { Veiled.LOGGER.warn("Could not remove uncommitted acoustic staging", failure); }
        }
    }

    private java.util.concurrent.CompletableFuture<Void> publishWorld(RuntimeMap runtime, MapDefinition definition,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        progress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.SAVING_WORLD);
        return worlds.publishEditorWorldAsync(runtime, definition, progress);
    }

    public void commitPublished(RuntimeMap runtime, MapDefinition definition,
            net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology, MetadataCommit mapCommit) {
        java.util.Objects.requireNonNull(topology);
        var result = commitPublishedAsync(runtime, definition, topology, mapCommit);
        if (runtime != null && runtime.level() != null) runtime.level().getServer().managedBlock(result::isDone);
        try { requireComplete(result.join()); }
        catch (java.util.concurrent.CompletionException failure) {
            Throwable cause = failure;
            while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) cause = cause.getCause();
            if (cause instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            throw failure;
        }
    }

    public void commitDraft(RuntimeMap runtime, MapDefinition definition, MetadataCommit mapCommit) {
        var result = commitDraftAsync(runtime, definition, mapCommit);
        if (runtime != null && runtime.level() != null) runtime.level().getServer().managedBlock(result::isDone);
        requireComplete(result.join());
    }

    public static void requireComplete(net.methanium.veiled.map.publication.PublicationOutcome outcome) {
        if (outcome instanceof net.methanium.veiled.map.publication.PublicationOutcome.Committed committed) {
            if (committed.finalization() == net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE) return;
            var failure = new MapStorageException(MapStorageException.Kind.COMMITTED_CLEANUP_FAILED, committed.receipt().definition().id(), null, java.util.List.of(), outcome);
            committed.diagnostics().forEach(failure::addSuppressed);
            throw failure;
        }
        if (outcome instanceof net.methanium.veiled.map.publication.PublicationOutcome.Unresolved unresolved) {
            var failure = new MapStorageException(MapStorageException.Kind.RECONCILIATION_REQUIRED, unresolved.requested().id(), unresolved.failure(), java.util.List.of(), outcome);
            failure.addSuppressed(unresolved.failure());
            throw failure;
        }
        var rejected = (net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted) outcome;
        if (rejected.finalization() == net.methanium.veiled.map.publication.PublicationOutcome.Finalization.RECOVERY_REQUIRED) {
            var failure = new MapStorageException(MapStorageException.Kind.RECONCILIATION_REQUIRED, rejected.requested().id(), rejected.failure(), java.util.List.of(), outcome);
            failure.addSuppressed(rejected.failure());
            throw failure;
        }
        throw new java.util.concurrent.CompletionException(rejected.failure());
    }
}
