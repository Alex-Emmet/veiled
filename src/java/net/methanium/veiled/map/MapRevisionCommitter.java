package net.methanium.veiled.map;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.world.WorldHost;

public final class MapRevisionCommitter {
    private final WorldHost worlds;
    private final MapSaveTransactionStore transactions;
    private final net.methanium.veiled.acoustic.AcousticArtifactStore acoustics;
    private final java.util.concurrent.Executor server;
    private final java.util.function.Consumer<String> recover;
    private final java.util.function.Predicate<MapDefinition> isCommitted;
    private final PublicationFaultInjector faults;

    public MapRevisionCommitter(WorldHost worlds, net.methanium.veiled.acoustic.AcousticArtifactStore acoustics,
            MapSaveTransactionStore transactions) {
        this(worlds, acoustics, transactions, Runnable::run, ignored -> {});
    }

    public MapRevisionCommitter(WorldHost worlds, net.methanium.veiled.acoustic.AcousticArtifactStore acoustics,
            MapSaveTransactionStore transactions, java.util.concurrent.Executor server, java.util.function.Consumer<String> recover) {
        this(worlds, acoustics, transactions, server, recover, ignored -> false);
    }

    public MapRevisionCommitter(WorldHost worlds, net.methanium.veiled.acoustic.AcousticArtifactStore acoustics,
            MapSaveTransactionStore transactions, java.util.concurrent.Executor server, java.util.function.Consumer<String> recover,
            java.util.function.Predicate<MapDefinition> isCommitted) {
        this(worlds, acoustics, transactions, server, recover, isCommitted, PublicationFaultInjector.NONE);
    }

    public MapRevisionCommitter(WorldHost worlds, net.methanium.veiled.acoustic.AcousticArtifactStore acoustics,
            MapSaveTransactionStore transactions, java.util.concurrent.Executor server, java.util.function.Consumer<String> recover,
            java.util.function.Predicate<MapDefinition> isCommitted, PublicationFaultInjector faults) {
        this.worlds = worlds;
        this.acoustics = java.util.Objects.requireNonNull(acoustics);
        this.transactions = transactions;
        this.server = server;
        this.recover = recover;
        this.isCommitted = isCommitted;
        this.faults = java.util.Objects.requireNonNull(faults);
    }

    public java.util.concurrent.CompletableFuture<Void> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            net.methanium.veiled.acoustic.AcousticTopology topology, Runnable mapCommit) {
        return commitAsync(MapSaveTransaction.SaveKind.PUBLISHED, runtime, definition, java.util.Objects.requireNonNull(topology), mapCommit);
    }

    public java.util.concurrent.CompletableFuture<Void> commitPublishedAsync(RuntimeMap runtime, MapDefinition definition,
            PublishedMapArtifacts artifacts, Runnable mapCommit) {
        return commitPublishedAsync(runtime, definition, artifacts.acoustics().withNavigation(artifacts.navigation()), mapCommit);
    }

    public java.util.concurrent.CompletableFuture<Void> commitDraftAsync(RuntimeMap runtime, MapDefinition definition, Runnable mapCommit) {
        return commitAsync(MapSaveTransaction.SaveKind.DRAFT, runtime, definition, null, mapCommit);
    }

    public java.util.concurrent.CompletableFuture<Void> commitMetadataAsync(MapDefinition definition,
            MapSaveTransaction.SaveKind kind, Runnable mapCommit) {
        if (definition.artifactRevision() >= definition.revision()) throw new IllegalArgumentException("Metadata save must reuse an earlier artifact revision");
        if (kind == MapSaveTransaction.SaveKind.PUBLISHED && definition.kind() == MapKind.LOBBY) {
            return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> {
                var topology = acoustics.load(definition.worldTemplateId(), definition.artifactRevision());
                var graph = acoustics.navigationArtifacts().loadArtifact(definition.worldTemplateId(), definition.artifactRevision()).graph();
                if (!topology.requiresMatchTemplate() || !topology.requiresNavigation() || !worlds.hasRuntimeTemplate(definition))
                    throw new IllegalStateException("Lobby publication artifacts are incomplete");
                net.methanium.veiled.navigation.NavigationGraphValidator.validateDestinations(graph,
                    net.methanium.veiled.map.spatial.SpatialDestinations.required(definition));
                return null;
            }).thenComposeAsync(ignored -> commitAsync(kind, null, definition, null, mapCommit), server);
        }
        return commitAsync(kind, null, definition, null, mapCommit);
    }

    private java.util.concurrent.CompletableFuture<Void> commitAsync(MapSaveTransaction.SaveKind kind, RuntimeMap runtime,
            MapDefinition definition, net.methanium.veiled.acoustic.AcousticTopology topology, Runnable mapCommit) {
        long publicationStarted = System.nanoTime();
        boolean metadataOnly = definition.artifactRevision() != definition.revision();
        if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly) {
            PublicationProfile.forKind(definition.kind()).requirements(topology != null && topology.navigation() != null);
        }
        if (transactions.hasTransactionForMap(definition.id())) recover.accept(definition.id());
        if (transactions.hasTransactionForMap(definition.id()))
            throw new IllegalStateException("Map has an unresolved save transaction: " + definition.id());
        boolean published = kind == MapSaveTransaction.SaveKind.PUBLISHED;
        boolean lobbyPublication = published && definition.kind() == MapKind.LOBBY;
        boolean navigationRequired = topology != null && topology.navigation() != null || lobbyPublication;
        var tx = new MapSaveTransaction(definition.id(), definition.worldTemplateId(), definition.revision(), definition, kind,
            MapSaveTransaction.Stage.PREPARED, navigationRequired,
            new PublicationRequirements(published, navigationRequired, published && (!metadataOnly || lobbyPublication)));
        transactions.write(tx);
        faults.after(PublicationCheckpoint.TRANSACTION_PREPARED);
        java.util.concurrent.CompletableFuture<Void> template;
        try { template = metadataOnly ? java.util.concurrent.CompletableFuture.completedFuture(null) : worlds.publishEditorWorldAsync(runtime, definition); }
        catch (RuntimeException failure) { template = java.util.concurrent.CompletableFuture.failedFuture(failure); }
        return template.thenComposeAsync(ignored -> {
            transactions.write(tx.withStage(MapSaveTransaction.Stage.TEMPLATE_PUBLISHED));
            faults.after(PublicationCheckpoint.TEMPLATE_PUBLISHED);
            if (kind != MapSaveTransaction.SaveKind.PUBLISHED || metadataOnly) return java.util.concurrent.CompletableFuture.completedFuture(null);
            var matchTemplate = worlds.publishMatchTemplateAsync(definition, topology);
            return matchTemplate.thenComposeAsync(nothing -> worlds.submitArtifact(
                net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_WRITE, () -> {
                acoustics.save(definition.worldTemplateId(), definition.artifactRevision(), topology.requiringMatchTemplate());
                return null;
            }), server);
        }, server).thenComposeAsync(ignored -> {
            if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                transactions.write(tx.withStage(MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED));
                faults.after(PublicationCheckpoint.ACOUSTICS_PUBLISHED);
            }
            if (topology == null || topology.navigation() == null) return java.util.concurrent.CompletableFuture.completedFuture(null);
            return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.NAVIGATION_ARTIFACT_WRITE, () -> {
                long bytes = acoustics.navigationArtifacts().save(definition.worldTemplateId(), definition.artifactRevision(), topology.navigation());
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.navigationArtifactBytes(definition.id(), definition.revision(), bytes);
                return null;
            });
        }, server).thenRunAsync(() -> {
            if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                if (topology != null && topology.navigation() != null) transactions.write(tx.withStage(MapSaveTransaction.Stage.NAVIGATION_PUBLISHED));
                faults.after(PublicationCheckpoint.NAVIGATION_PUBLISHED);
            }
            long start = System.nanoTime();
            mapCommit.run();
            faults.after(PublicationCheckpoint.MAP_METADATA_COMMITTED);
            Veiled.LOGGER.info("Map {} metadata commitment completed in {} ms", definition.id(), (System.nanoTime() - start) / 1_000_000.0);
            if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly) worlds.publishCompiledAcoustics(definition, topology.requiringMatchTemplate());
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.publicationCommitted(definition.id(), definition.revision(), System.nanoTime() - publicationStarted);
            try { transactions.delete(definition.id()); }
            catch (RuntimeException cleanup) { Veiled.LOGGER.error("Map {} committed but transaction cleanup failed", definition.id(), cleanup); }
            faults.after(PublicationCheckpoint.TRANSACTION_REMOVED);
        }, server).handleAsync((ignored, failure) -> {
            if (failure != null) {
                try { recover.accept(definition.id()); }
                catch (RuntimeException recoveryFailure) { failure.addSuppressed(recoveryFailure); }
                if (isCommitted.test(definition)) {
                    Veiled.LOGGER.error("Map {} checkpoint committed, but post-save processing failed", definition.id(), failure);
                    var committed = net.methanium.veiled.server.VeiledOperationException.translated("error.veiled.map.checkpoint_committed_cleanup_failed");
                    committed.addSuppressed(failure);
                    throw committed;
                }
                throw new java.util.concurrent.CompletionException(failure);
            }
            return null;
        }, server);
    }

    public void commitPublished(RuntimeMap runtime, MapDefinition definition,
            net.methanium.veiled.acoustic.AcousticTopology topology, Runnable mapCommit) {
        java.util.Objects.requireNonNull(topology);
        var result = commitPublishedAsync(runtime, definition, topology, mapCommit);
        if (runtime != null && runtime.level() != null) runtime.level().getServer().managedBlock(result::isDone);
        try { result.join(); }
        catch (java.util.concurrent.CompletionException failure) {
            Throwable cause = failure;
            while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) cause = cause.getCause();
            if (cause instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            throw failure;
        }
    }

    public void commitDraft(RuntimeMap runtime, MapDefinition definition, Runnable mapCommit) {
        if (transactions.hasTransactionForMap(definition.id())) {
            throw new IllegalStateException("Map has an unresolved save transaction: " + definition.id());
        }
        MapSaveTransaction transaction = new MapSaveTransaction(definition.id(), definition.worldTemplateId(),
            definition.revision(), definition, MapSaveTransaction.SaveKind.DRAFT, MapSaveTransaction.Stage.PREPARED);
        transactions.write(transaction);
        faults.after(PublicationCheckpoint.TRANSACTION_PREPARED);

        // A failed publication may have reached its final directory. Recovery inspects the filesystem.
        worlds.publishEditorWorld(runtime, definition);
        transactions.write(transaction.withStage(MapSaveTransaction.Stage.TEMPLATE_PUBLISHED));
        faults.after(PublicationCheckpoint.TEMPLATE_PUBLISHED);
        // Once the map write begins, only recovery may decide which artifact won the race.
        mapCommit.run();
        faults.after(PublicationCheckpoint.MAP_METADATA_COMMITTED);
        try {
            transactions.delete(definition.id());
        } catch (RuntimeException cleanup) {
            Veiled.LOGGER.error("Map {} was committed but its completed save transaction could not be removed",
                definition.id(), cleanup);
        }
        faults.after(PublicationCheckpoint.TRANSACTION_REMOVED);
    }
}
