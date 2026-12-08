package net.methanium.veiled.map.persistence;

import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.Stage;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.publication.PublicationCheckpoint;
import net.methanium.veiled.map.publication.PublicationFaultInjector;
import net.methanium.veiled.map.publication.PublicationProfile;
import net.methanium.veiled.map.publication.PublicationOutcome;
import net.methanium.veiled.map.publication.PublicationProgress;
import net.methanium.veiled.map.publication.PublicationRecoveryEvidence;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRequirements;
import net.methanium.veiled.map.publication.PublishedMapArtifacts;
import net.methanium.veiled.map.runtime.RuntimeMap;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.api.PublicationWorlds;
import net.methanium.veiled.infrastructure.world.api.PublicationWorlds.SealedEditorWorld;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

public final class MapRevisionCommitter {
    private final PublicationWorlds worlds;
    private final MapStorageCoordinator storage;
    private final net.methanium.veiled.map.publication.ReservedPublicationRecovery reconcile;
    @FunctionalInterface
    public interface PersistMetadata {
        MapRepository.PersistedDefinition persist(java.util.function.Consumer<MapSaveTransaction.NativeCheckpoint> journal) throws Exception;
    }

    public record MetadataCommit(Runnable validateOnServer, PersistMetadata persistOnStorage,
            java.util.function.Consumer<MapRepository.PersistedDefinition> installOnServer) {
        public MetadataCommit(Runnable validateOnServer, java.util.concurrent.Callable<MapRepository.PersistedDefinition> persistOnStorage,
                java.util.function.Consumer<MapRepository.PersistedDefinition> installOnServer) {
            java.util.Objects.requireNonNull(persistOnStorage);
            this(validateOnServer, ignored -> persistOnStorage.call(), installOnServer);
        }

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
    private record ImmutableRecovery(ImmutableMapPublication publication, boolean commitAdmitted) {}
    private final java.util.Map<String, ImmutableRecovery> immutableRecoveries = new java.util.HashMap<>();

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

    public CanonicalMapFork reserveFork(MapRepository repository,
            net.methanium.veiled.infrastructure.world.PublishedMatchSource source, String target,
            java.util.UUID workspace, java.util.UUID actor) {
        return new CanonicalMapFork(storage, worlds, server, repository, source, target, workspace, actor);
    }

    public CanonicalMapFork reserveFork(MapRepository repository,
            net.methanium.veiled.infrastructure.world.PublishedMatchSource source, String target,
            java.util.UUID workspace, java.util.UUID actor, MapStorageCoordinator.Reservation reservation) {
        return new CanonicalMapFork(storage, worlds, server, repository, source, target, workspace, actor, reservation);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationRecoveryEvidence> recover(
            MapDefinition definition, net.methanium.veiled.map.publication.PublicationOutcome retained) {
        var immutable = immutableRecoveries.get(definition.id());
        if (immutable != null) return recoverImmutable(immutable);
        var reservation = storage.reserve(definition.id(), definition.worldTemplateId());
        java.util.concurrent.CompletableFuture<Boolean> attempt;
        try { attempt = reconcile.reconcile(reservation, definition); }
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

    public java.util.concurrent.CompletableFuture<PublicationOutcome> commitImmutableAsync(RuntimeMap runtime,
            ImmutableMapPublication publication, MapCompilationResult products,
            MetadataCommit mapCommit, PublicationProgress progress, PreparationTrace trace) {
        return commitImmutableAsync(publication, products, mapCommit, progress, trace,
            topology -> worlds.installPublishedWorldAsync(runtime, publication.definition(), topology, publication.repository(),
                publication.intent(), PublicationProgress.NONE));
    }

    public CompletableFuture<SealedEditorWorld> captureEditorWorld(RuntimeMap editor, MapDefinition definition,
            PublicationProgress progress, IoCancellation cancellation) {
        return worlds.captureEditorWorld(editor, definition, progress, cancellation);
    }

    public CompletableFuture<PublicationOutcome> commitSealedAsync(SealedEditorSnapshot snapshot, MapCompilationResult products,
            MetadataCommit mapCommit, PublicationProgress progress, PreparationTrace trace) {
        var publication = snapshot.publication();
        return commitImmutableAsync(publication, products, mapCommit, progress, trace,
            topology -> snapshot.world().install(topology, publication.repository(), publication.intent(), PublicationProgress.NONE));
    }

    private CompletableFuture<PublicationOutcome> commitImmutableAsync(ImmutableMapPublication publication,
            MapCompilationResult products, MetadataCommit mapCommit, PublicationProgress progress, PreparationTrace trace,
            Function<AcousticTopology, CompletableFuture<Void>> installWorld) {
        var definition = publication.definition();
        var reservation = storage.reserve(definition.id(), definition.worldTemplateId());
        var commitAdmitted = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            var installation = prepareImmutableArtifacts(publication, products, reservation, progress, trace, installWorld);
            var workflow = installation.thenComposeAsync(ignored -> {
                    mapCommit.validateOnServer().run();
                    progress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COMMITTING);
                    long queued = trace.now();
                    return storage.submit(reservation, () -> {
                        try (var span = trace.enter(Stage.METADATA_COMMIT, queued, Stage.WORLD_PUBLICATION,
                                Stage.ACOUSTIC_PUBLICATION, Stage.NAVIGATION_PUBLICATION, Stage.RECEIPT_VERIFICATION)) {
                            commitAdmitted.set(true);
                            var result = publication.commit();
                            span.complete(1, 0);
                            return result;
                        }
                    });
                }, server).handleAsync((attempt, failure) -> {
                    if (failure != null && !commitAdmitted.get()) return abortImmutableAsync(publication, failure);
                    return java.util.concurrent.CompletableFuture.completedFuture(
                        adoptImmutable(publication, mapCommit, trace, attempt, failure));
                }, server).thenCompose(result -> result);
            return workflow.whenCompleteAsync((ignored, failure) -> {
                try {
                    if (products != null) products.discard();
                } finally {
                    reservation.close();
                }
            }, server).copy();
        } catch (RuntimeException | Error failure) {
            reservation.close();
            if (products != null) products.discard();
            throw failure;
        }
    }

    private java.util.concurrent.CompletableFuture<Void> prepareImmutableArtifacts(
            ImmutableMapPublication publication, MapCompilationResult products, MapStorageCoordinator.Reservation reservation,
            PublicationProgress progress, PreparationTrace trace, Function<AcousticTopology, CompletableFuture<Void>> installWorld) {
        var jobs = new java.util.ArrayList<PublicationPreparationBatch.Operation>();
        if (publication.requiresCompilation() || publication.rebuildsRuntimePreparation()) {
            progress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.PREPARING_TRANSACTION);
        }
        if (publication.reusesArtifacts()) {
            jobs.add(new PublicationPreparationBatch.Operation(PublicationRepository.ArtifactKind.MATCH_TEMPLATE,
                () -> storage.submit(reservation, () -> {
                    publication.installReused();
                    return null;
                })));
            if (publication.requiresCompilation()) jobs.add(navigationInstallation(publication, products, trace));
            if (publication.rebuildsRuntimePreparation()) {
                jobs.add(new PublicationPreparationBatch.Operation(PublicationRepository.ArtifactKind.RUNTIME_PREP,
                    () -> worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.POSITION_PLAN_BUILD, () -> {
                        publication.installRuntimePreparation();
                        return null;
                    })));
            }
            return PublicationPreparationBatch.start(jobs).thenCompose(ignored -> installDefinition(publication, reservation, trace));
        }

        var worldTopology = products.topology().requiringMatchTemplate();
        if (products.hasNavigationOutput()) worldTopology = worldTopology.requiringNavigation();
        var topology = worldTopology;
        jobs.add(new PublicationPreparationBatch.Operation(PublicationRepository.ArtifactKind.MATCH_TEMPLATE,
            () -> trace.await(Stage.WORLD_PUBLICATION, Stage.MEDIA_VALIDATION, () -> installWorld.apply(topology))));
        jobs.add(new PublicationPreparationBatch.Operation(PublicationRepository.ArtifactKind.ACOUSTIC, () -> {
            long queued = trace.now();
            return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_WRITE, () -> {
                publication.installAcoustics(acoustics, products, trace, queued);
                return null;
            });
        }));
        jobs.add(navigationInstallation(publication, products, trace));
        var kind = PublicationRepository.ArtifactKind.RUNTIME_PREP;
        if (publication.intent().required().containsKey(kind)) {
            jobs.add(new PublicationPreparationBatch.Operation(kind,
                () -> worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.POSITION_PLAN_BUILD, () -> {
                    net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationPublication.install(
                        publication.repository(), publication.intent(), publication.definition(), topology);
                    return null;
                })));
        }
        jobs.add(new PublicationPreparationBatch.Operation(PublicationRepository.ArtifactKind.MAP_DEFINITION,
            () -> installDefinition(publication, reservation, trace)));
        return PublicationPreparationBatch.start(jobs);
    }

    private PublicationPreparationBatch.Operation navigationInstallation(ImmutableMapPublication publication,
            MapCompilationResult products, PreparationTrace trace) {
        return new PublicationPreparationBatch.Operation(PublicationRepository.ArtifactKind.NAVIGATION, () -> {
            long queued = trace.now();
            return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.NAVIGATION_ARTIFACT_WRITE, () -> {
                publication.installNavigation(products, trace, queued);
                return null;
            });
        });
    }

    private CompletableFuture<Void> installDefinition(ImmutableMapPublication publication, MapStorageCoordinator.Reservation reservation,
            PreparationTrace trace) {
        long queued = trace.now();
        return storage.submit(reservation, () -> {
            publication.installDefinition(trace, queued);
            return null;
        });
    }

    public java.util.concurrent.CompletableFuture<PublicationOutcome> abortImmutableAsync(ImmutableMapPublication publication,
            Throwable failure) {
        return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.DEFERRED_CLEANUP, publication::cancel)
            .handleAsync((outcome, cancellationFailure) -> {
                if (cancellationFailure != null || outcome.state() == PublicationRepository.State.COMMITTED) {
                    if (cancellationFailure != null && cancellationFailure != failure) failure.addSuppressed(cancellationFailure);
                    immutableRecoveries.put(publication.definition().id(), new ImmutableRecovery(publication, false));
                    return new PublicationOutcome.Unresolved(publication.definition(), failure);
                }
                return new PublicationOutcome.NotCommitted(publication.definition(), PublicationOutcome.Finalization.COMPLETE, failure);
            }, server);
    }

    private PublicationOutcome adoptImmutable(ImmutableMapPublication publication, MetadataCommit mapCommit, PreparationTrace trace,
            PublicationRepository.Attempt attempt, Throwable failure) {
        var definition = publication.definition();
        if (failure == null && attempt instanceof PublicationRepository.Uncertain uncertain) failure = uncertain.failure();
        if (failure != null) {
            immutableRecoveries.put(definition.id(), new ImmutableRecovery(publication, true));
            return new PublicationOutcome.Unresolved(definition, failure);
        }
        var confirmed = (PublicationRepository.Confirmed) attempt;
        if (confirmed.outcome().state() == PublicationRepository.State.PENDING) {
            immutableRecoveries.put(definition.id(), new ImmutableRecovery(publication, true));
            return new PublicationOutcome.Unresolved(definition, new IllegalStateException("Publication awaits verified artifacts"));
        }
        if (confirmed.outcome().state() != PublicationRepository.State.COMMITTED) {
            return new PublicationOutcome.NotCommitted(definition, PublicationOutcome.Finalization.COMPLETE,
                new IllegalStateException("Publication " + confirmed.outcome().state()));
        }
        var receipt = publication.ownerReceipt();
        var diagnostics = new java.util.ArrayList<Throwable>();
        confirmed.cleanupFailure().ifPresent(diagnostics::add);
        try (var span = trace.enter(Stage.OWNER_ADOPTION, trace.now(), Stage.METADATA_COMMIT)) {
            faults.after(PublicationCheckpoint.MAP_METADATA_COMMITTED);
            mapCommit.installOnServer().accept(receipt);
            span.complete(1, 0);
            return new PublicationOutcome.Committed(receipt, PublicationOutcome.Finalization.COMPLETE, diagnostics);
        } catch (RuntimeException adoptionFailure) {
            diagnostics.add(adoptionFailure);
            immutableRecoveries.put(definition.id(), new ImmutableRecovery(publication, true));
            return new PublicationOutcome.Committed(receipt, PublicationOutcome.Finalization.RECOVERY_REQUIRED, diagnostics);
        }
    }

    private java.util.concurrent.CompletableFuture<PublicationRecoveryEvidence> recoverImmutable(ImmutableRecovery recovery) {
        var publication = recovery.publication();
        var definition = publication.definition();
        var reservation = storage.reserve(definition.id(), definition.worldTemplateId());
        return storage.submit(reservation, () -> {
            var state = PublicationRepository.State.PENDING;
            if (recovery.commitAdmitted()) {
                var result = publication.commit();
                if (result instanceof PublicationRepository.Uncertain uncertain) {
                    throw new java.io.IOException("Publication outcome remains uncertain", uncertain.failure());
                }
                state = ((PublicationRepository.Confirmed) result).outcome().state();
            }
            if (state == PublicationRepository.State.PENDING) state = publication.cancel().state();
            if (state == PublicationRepository.State.COMMITTED) {
                var checked = publication.repository().manifest(publication.intent().id()).orElseThrow();
                if (checked.unavailableReason().isPresent()) throw new java.io.IOException(checked.unavailableReason().orElseThrow());
                return new PublicationRecoveryEvidence(publication.ownerReceipt(), false, true);
            }
            return new PublicationRecoveryEvidence(null, true, true);
        }).whenCompleteAsync((evidence, failure) -> {
            if (failure == null) immutableRecoveries.remove(definition.id(), recovery);
            reservation.close();
        }, server).copy();
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology, MetadataCommit mapCommit) {
        return commitPublishedAsync(runtime, definition, new MapCompilationResult(topology), mapCommit);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            MapCompilationResult products, MetadataCommit mapCommit) {
        return commitPublishedAsync(runtime, definition, products, mapCommit, net.methanium.veiled.map.publication.PublicationProgress.NONE);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            MapCompilationResult products, MetadataCommit mapCommit,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        return commitPublishedAsync(runtime, definition, products, mapCommit, progress, null);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            MapCompilationResult products, MetadataCommit mapCommit,
            net.methanium.veiled.map.publication.PublicationProgress progress, PreparationTrace trace) {
        java.util.Objects.requireNonNull(products);
        try {
            return commitAsync(MapSaveTransaction.SaveKind.PUBLISHED, runtime, definition, products, null, mapCommit, progress, trace)
                .whenComplete((ignored, failure) -> products.discard()).copy();
        } catch (RuntimeException | Error failure) {
            products.discard();
            throw failure;
        }
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            PublishedMapArtifacts artifacts, MetadataCommit mapCommit) {
        return commitPublishedAsync(runtime, definition, new MapCompilationResult(artifacts.acoustics(), artifacts.navigation()), mapCommit);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitDraftAsync(RuntimeMap runtime, MapDefinition definition, MetadataCommit mapCommit) {
        return commitDraftAsync(runtime, definition, mapCommit, net.methanium.veiled.map.publication.PublicationProgress.NONE);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitDraftAsync(RuntimeMap runtime, MapDefinition definition,
            MetadataCommit mapCommit, net.methanium.veiled.map.publication.PublicationProgress progress) {
        return commitDraftAsync(runtime, definition, mapCommit, progress, null);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitDraftAsync(RuntimeMap runtime, MapDefinition definition,
            MetadataCommit mapCommit, net.methanium.veiled.map.publication.PublicationProgress progress, PreparationTrace trace) {
        return commitAsync(MapSaveTransaction.SaveKind.DRAFT, runtime, definition, null, null, mapCommit, progress, trace);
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
        return commitMetadataAsync(definition, previous, kind, mapCommit, progress, null);
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitMetadataAsync(MapDefinition definition, MapDefinition previous,
            MapSaveTransaction.SaveKind kind, MetadataCommit mapCommit, net.methanium.veiled.map.publication.PublicationProgress progress, PreparationTrace trace) {
        if (definition.artifactRevision() >= definition.revision()) throw new IllegalArgumentException("Metadata save must reuse an earlier artifact revision");
        return commitAsync(kind, null, definition, null, previous, mapCommit, progress, trace);
    }

    private java.util.concurrent.CompletableFuture<net.methanium.veiled.map.publication.PublicationOutcome> commitAsync(MapSaveTransaction.SaveKind kind, RuntimeMap runtime,
            MapDefinition definition, MapCompilationResult products,
            MapDefinition previous, MetadataCommit mapCommit,
            net.methanium.veiled.map.publication.PublicationProgress progress, PreparationTrace saveTrace) {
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
        var durableReceipt = new java.util.concurrent.atomic.AtomicReference<MapRepository.PersistedDefinition>();
        var metadataStarted = new java.util.concurrent.atomic.AtomicBoolean();
        var publicationStorageAvailable = new java.util.concurrent.atomic.AtomicBoolean();
        boolean metadataOnly = definition.artifactRevision() != definition.revision();
        boolean hasNavigation = products != null && products.hasNavigationOutput();
        var topology = products == null ? null : products.topology();
        var publishedTopology = hasNavigation ? topology.requiringNavigation() : topology;
        if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly) {
            PublicationProfile.forKind(definition.kind()).requirements(hasNavigation);
            var input = NavigationValidationInput.from(definition);
            var staged = products == null ? null : products.stagedNavigation().orElse(null);
            if (staged == null ? input.hasPaths() : !staged.matches(definition.artifactRevision(), input))
                throw new IllegalArgumentException("Navigation compilation does not match the published definition");
        }
        var reservation = storage.reserve(definition.id(), definition.worldTemplateId());
        var trace = saveTrace == null ? new PreparationTrace(reservation.id()) : saveTrace;
        var publicationIdentity = net.methanium.veiled.debug.performance.ObservedOperationIdentity.root(trace.operation());
        boolean published = kind == MapSaveTransaction.SaveKind.PUBLISHED;
        boolean lobbyPublication = published && definition.kind() == MapKind.LOBBY;
        boolean navigationRequired = hasNavigation || lobbyPublication || published && definition.paths().hasAuthoredIntent();
        var tx = new MapSaveTransaction(definition.id(), definition.worldTemplateId(), definition.revision(), definition, kind,
            MapSaveTransaction.Stage.PREPARED, navigationRequired,
            new PublicationRequirements(published, navigationRequired, published && (!metadataOnly || lobbyPublication)))
            .withPublicationId(trace.operation());
        var acousticReceipt = new java.util.concurrent.atomic.AtomicReference<AcousticValidationReceipt>();
        var navigationReceipt = new java.util.concurrent.atomic.AtomicReference<NavigationMetadata>();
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
                    navigationReceipt.set(acoustics.navigationArtifacts().validate(definition.worldTemplateId(), definition.artifactRevision(),
                        NavigationValidationInput.from(definition), cancellation::check));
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
            : trace.await(Stage.WORLD_PUBLICATION, Stage.MEDIA_VALIDATION,
                () -> publishWorld(runtime, definition, safeProgress)), server).thenCompose(ignored -> storage.submit(reservation, () -> {
                transactions.write(tx.withStage(MapSaveTransaction.Stage.TEMPLATE_PUBLISHED));
                faults.after(PublicationCheckpoint.TEMPLATE_PUBLISHED); return null;
            })).thenComposeAsync(ignored -> {
            if (kind != MapSaveTransaction.SaveKind.PUBLISHED || metadataOnly) return java.util.concurrent.CompletableFuture.completedFuture(null);
            safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.PREPARING_TEMPLATE);
            var matchTemplate = trace.await(Stage.MATCH_TEMPLATE, Stage.WORLD_PUBLICATION,
                () -> worlds.publishMatchTemplateAsync(definition, publishedTopology));
            return matchTemplate.thenComposeAsync(nothing -> {
                safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.WRITING_ACOUSTICS);
                long queued = trace.now();
                return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_WRITE, () -> {
                    try (var span = trace.enter(Stage.ACOUSTIC_PUBLICATION, queued, Stage.MATCH_TEMPLATE, Stage.ACOUSTIC_VALIDATION)) {
                        var receipt = acoustics.publishValidated(tx.acousticBinding(), publishedTopology.requiringMatchTemplate(), new IoCancellation());
                        acousticReceipt.set(receipt);
                        span.complete(1, receipt.encodedBytes());
                        return null;
                    }
                });
            }, server);
        }, server).thenCompose(ignored -> storage.submit(reservation, () -> {
            if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                transactions.write(tx.withAcousticReceipt(acousticReceipt.get()).withStage(MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED));
                faults.after(PublicationCheckpoint.ACOUSTICS_PUBLISHED);
            }
            return null;
        })).thenComposeAsync(ignored -> {
            if (!hasNavigation) return java.util.concurrent.CompletableFuture.completedFuture(null);
            safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.WRITING_NAVIGATION);
            long queued = trace.now();
            return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.NAVIGATION_ARTIFACT_WRITE, () -> {
                try (var span = trace.enter(Stage.NAVIGATION_PUBLICATION, queued, Stage.ACOUSTIC_PUBLICATION, Stage.NAVIGATION_COMPILE)) {
                    var navigation = acoustics.navigationArtifacts();
                    var staged = products.stagedNavigation();
                    long bytes = staged.isPresent()
                        ? navigation.save(definition.worldTemplateId(), definition.artifactRevision(), staged.orElseThrow())
                        : navigation.save(definition.worldTemplateId(), definition.artifactRevision(), products.navigation().orElseThrow());
                    var verified = staged.isPresent() ? staged.orElseThrow().metadata()
                        : navigation.validate(definition.worldTemplateId(), definition.artifactRevision(),
                            NavigationValidationInput.from(definition), new IoCancellation()::check);
                    navigationReceipt.set(verified);
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.navigationArtifactBytes(definition.id(), definition.revision(), bytes);
                    span.complete(1, bytes);
                    return null;
                }
            });
        }, server).thenCompose(ignored -> storage.submit(reservation, () -> {
            if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                if (hasNavigation)
                    transactions.write(tx.withAcousticReceipt(acousticReceipt.get()).withStage(MapSaveTransaction.Stage.NAVIGATION_PUBLISHED));
                faults.after(PublicationCheckpoint.NAVIGATION_PUBLISHED);
            }
            return null;
        })).thenComposeAsync(ignored -> {
            mapCommit.validateOnServer().run();
            safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COMMITTING);
            long queued = trace.now();
            return storage.submit(reservation, () -> {
                if (published) {
                    try (var span = trace.enter(Stage.RECEIPT_VERIFICATION, queued, Stage.ACOUSTIC_PUBLICATION, Stage.NAVIGATION_PUBLICATION)) {
                        var receipt = acousticReceipt.get();
                        receipt.requireBinding(tx.acousticBinding());
                        var cancellation = new IoCancellation();
                        acoustics.verifyPublishedBytes(receipt, cancellation);
                        var verifiedNavigation = navigationReceipt.get();
                        if (verifiedNavigation != null)
                            acoustics.navigationArtifacts().verifyPublishedBytes(definition.worldTemplateId(), verifiedNavigation, cancellation::check);
                        span.complete(verifiedNavigation == null ? 1 : 2,
                            receipt.encodedBytes() + (verifiedNavigation == null ? 0 : verifiedNavigation.encodedBytes()));
                    }
                }
                var predecessor = published ? Stage.RECEIPT_VERIFICATION : metadataOnly ? Stage.MEDIA_VALIDATION : Stage.WORLD_PUBLICATION;
                try (var span = trace.enter(Stage.METADATA_COMMIT, published ? trace.now() : queued, predecessor)) {
                    metadataStarted.set(true);
                    var receipt = java.util.Objects.requireNonNull(mapCommit.persistOnStorage().persist(checkpoint ->
                        transactions.write(tx.withStage(MapSaveTransaction.Stage.TEMPLATE_PUBLISHED).withNativeCheckpoint(checkpoint))),
                        "Metadata persistence returned no receipt");
                    durableReceipt.set(receipt);
                    faults.after(PublicationCheckpoint.MAP_METADATA_COMMITTED);
                    span.complete(1, 0);
                    return receipt;
                }
            }).thenApply(receipt -> java.util.Map.entry(trace.now(), receipt)).thenAcceptAsync(ready -> {
                try (var span = trace.enter(Stage.OWNER_ADOPTION, ready.getKey(), Stage.METADATA_COMMIT)) {
                    mapCommit.installOnServer().accept(ready.getValue());
                    span.complete(1, 0);
                }
            }, server);
        }, server).thenRunAsync(() -> {
            safeProgress.entered(net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.FINALIZING);
            if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly) worlds.publishCompiledAcoustics(definition, publishedTopology.requiringMatchTemplate());
            if (saveTrace == null) net.methanium.veiled.debug.performance.PerformanceRegistry.shared.publicationFinished(definition.id(), definition.revision(),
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
            try { recovery = reconcile.reconcile(reservation, definition); }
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
