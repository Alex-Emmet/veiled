package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventoryReader;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceLease;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationCompiler;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactIntegrityException;
import net.methanium.veiled.server.lobby.LobbyCartographyArchive;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

final class RuntimeArtifactResidency {
    private static final Key COMPILER_CLEANUP = new Key("compiler", "cleanup", 0, "", "", "");
    interface Submitter {
        <T> CompletableFuture<T> submit(PerformanceStage stage, Callable<T> operation);
    }

    record LoadedArtifacts(AcousticTopology topology, NavigationSourceLease source,
            NavigationTransferData navigation, boolean matchTemplate, Runnable acousticPin,
            Supplier<AutoCloseable> retain, LobbyChunkPlan lobbyPlan, CartographyArchive.Opened cartography,
            RuntimePreparationCompiler.Plan runtimePreparation, BundleDisposalProgress disposal) implements AutoCloseable {
        LoadedArtifacts(AcousticTopology topology, NavigationSourceLease source, NavigationTransferData navigation,
                boolean matchTemplate, Runnable acousticPin, Supplier<AutoCloseable> retain, LobbyChunkPlan lobbyPlan,
                CartographyArchive.Opened cartography, RuntimePreparationCompiler.Plan runtimePreparation) {
            this(topology, source, navigation, matchTemplate, acousticPin, retain, lobbyPlan, cartography, runtimePreparation,
                new BundleDisposalProgress(topology, source, cartography, acousticPin));
        }

        LoadedArtifacts attach(Supplier<AutoCloseable> retain) {
            return new LoadedArtifacts(topology, source, navigation, matchTemplate, acousticPin, retain, lobbyPlan, cartography,
                runtimePreparation, disposal);
        }

        @Override public void close() {
            try {
                disposal.close();
            } catch (RuntimeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new IllegalStateException("Artifact disposal incomplete", failure);
            }
        }
    }

    private record Key(String namespace, String templateId, long revision, String destinationDigest, String pathDigest,
            String compilationFingerprint) {}

    private static final class LoadEntry {
        final Key key;
        final IoCancellation cancellation = new IoCancellation();
        final AtomicReference<ResolvedMatchSource> readPin;
        final NavigationValidationInput input;
        final ResolvedMatchSource source;
        final Map<MatchChunkPreparation, CompletableFuture<LoadedArtifacts>> subscribers = new IdentityHashMap<>();
        final java.util.function.Consumer<ResolvedMatchSource> retirePin;
        boolean waiting = true;

        LoadEntry(Key key, NavigationValidationInput input, ResolvedMatchSource source,
                java.util.function.Consumer<ResolvedMatchSource> retirePin) {
            this.key = key;
            this.retirePin = retirePin;
            this.input = input;
            this.source = source;
            readPin = new AtomicReference<>(source == null ? null : source.retain());
        }

        synchronized void closePin() {
            var pin = readPin.get();
            if (pin == null) return;
            retirePin.accept(pin);
            readPin.set(null);
        }
    }

    private final BiPredicate<String, Long> hasMatchTemplate;
    private final AcousticArtifactStore acousticArtifacts;
    private final Submitter submitter;
    private final WorldIoExecutor navigationWorker;
    private final Executor server;
    private final WorldIoExecutor disposalWorker;
    private CompletableFuture<Void> disposalDrain;
    private final java.util.concurrent.atomic.AtomicInteger pendingDeliveries = new java.util.concurrent.atomic.AtomicInteger();
    private final Function<String, ResolvedMatchSource> sources;
    private final ArtifactResidency<Key, LoadedArtifacts> artifacts;
    private final Set<CompletableFuture<Void>> navigationReleases = ConcurrentHashMap.newKeySet();
    private final NavigationAccounting navigationAccounting = new NavigationAccounting();
    private final Map<String, ArtifactResidency<Key, LoadedArtifacts>.Lease> runtimeArtifacts = new HashMap<>();
    private final Map<MatchChunkPreparation, ArtifactResidency<Key, LoadedArtifacts>.Lease> preparationArtifacts = new IdentityHashMap<>();
    private final Map<MatchChunkPreparation, LoadEntry> subscriptions = new IdentityHashMap<>();
    private final Map<Key, LoadEntry> loads = new LinkedHashMap<>();

    RuntimeArtifactResidency(long retentionBytes, BiPredicate<String, Long> hasMatchTemplate, AcousticArtifactStore acousticArtifacts,
            Submitter submitter, WorldIoExecutor navigationWorker, Executor server, Function<String, ResolvedMatchSource> sources) {
        this.hasMatchTemplate = hasMatchTemplate;
        this.acousticArtifacts = acousticArtifacts;
        this.submitter = submitter;
        this.navigationWorker = navigationWorker;
        this.server = server;
        this.sources = sources;
        disposalWorker = navigationWorker == null ? null : new WorldIoExecutor("Veiled-Artifact-Disposal", 64);
        this.artifacts = new ArtifactResidency<>(retentionBytes, 2_000_000, this::submitDisposal);
    }

    private void submitDisposal(Runnable task) {
        if (disposalWorker == null) {
            task.run();
            return;
        }
        var submission = disposalWorker.submit(() -> { task.run(); return null; });
        if (!submission.admitted()) throw new RejectedExecutionException("Artifact disposal was not admitted");
        submission.workerFinished().thenRun(artifacts::pumpDisposals);
    }

    boolean finishShutdown(net.minecraft.server.MinecraftServer server,
            net.methanium.veiled.server.lifecycle.ShutdownDeadline deadline) {
        clear();
        return deadline.await(server, this::retirementSettled);
    }

    private boolean retirementSettled() {
        artifacts.retryDisposals(16);
        if (pendingDeliveries.get() != 0 || artifacts.status().owners() != 0 || !navigationReleases.isEmpty()) return false;
        if (disposalWorker == null) return true;
        if (disposalDrain == null) disposalDrain = disposalWorker.drain();
        return disposalDrain.isDone();
    }

    ArtifactResidency.Status status() { return artifacts.status(); }
    NavigationAccounting.Usage navigationUsage() { return navigationAccounting.usage(); }
    int loadCount() { return loads.size(); }

    private CompletableFuture<Void> retireNavigationAfter(CompletableFuture<Void> finished, AutoCloseable resource) {
        var receipt = DetachedStorageDrain.releaseAfterRetrying("Navigation transfer source", finished, resource).settled();
        navigationReleases.add(receipt);
        receipt.thenRun(() -> navigationReleases.remove(receipt));
        return receipt;
    }

    void retireSource(ResolvedMatchSource source) {
        retireSourceTracked(source);
    }

    CompletableFuture<Void> retireSourceTracked(ResolvedMatchSource source) {
        var definition = source.definition();
        var key = new Key(source.namespace(), definition.worldTemplateId(), definition.artifactRevision(), "", "", "");
        return discardOwnedTracked(key, new LoadedArtifacts(null, null, null, false, source::close, null, null, null, null));
    }

    private AutoCloseable retainNavigationPin(ResolvedMatchSource source) {
        if (source == null) return null;
        var retained = source.retain();
        // Retire publication pins outside the executor that also closes cartography.
        return source.publicationId() == null ? retained : () -> retireSource(retained);
    }

    void retireCleanup(AutoCloseable resource) {
        retireCleanupTracked(resource);
    }

    CompletableFuture<Void> retireCleanupTracked(AutoCloseable resource) {
        return discardOwnedTracked(COMPILER_CLEANUP, new LoadedArtifacts(null, null, null, false, () -> {
            try {
                resource.close();
            } catch (Exception failure) {
                throw new IllegalStateException("Artifact resource cleanup incomplete", failure);
            }
        }, null, null, null, null));
    }

    Callable<LoadedArtifacts> lobbyRead(RuntimeMap runtime, LobbyRelease release,
            net.methanium.veiled.server.lobby.bootstrap.InstalledLobby installed,
            net.methanium.veiled.infrastructure.world.storage.IoCancellation cancellation,
            java.util.function.Consumer<AutoCloseable> retire) {
        var publication = installed == null ? sources.apply(runtime.runtimeId()) : null;
        var store = installed != null ? installed.assets().acoustics()
            : publication != null ? publication.acoustics() : acousticArtifacts;
        var root = store.worldRoot();
        return () -> {
            cancellation.check();
            AutoCloseable pin = installed != null ? installed.assets().retain() : publication == null ? null : publication.retain();
            Runnable releasePin = pin == null ? null : () -> {
                try { pin.close(); }
                catch (Exception failure) { throw new IllegalStateException("Could not release lobby source", failure); }
            };
            AcousticTopology topology = null;
            CartographyArchive.Opened cartography = null;
            NavigationSourceLease source = null;
            try {
                try (var inventory = installed != null ? installed.assets().inventory(cancellation)
                        : LobbyArtifactInventoryReader.inline(release.artifacts(), cancellation)) {
                    LobbyReleaseStore.verifyFilesAndCount(root, inventory, cancellation);
                }
                cartography = LobbyCartographyArchive.open(root, release.cartographyArchive(), cancellation);
                var map = release.definition();
                net.methanium.veiled.tutorial.TutorialLessonRegistry.validate(map);
                if (release.compatibility() != null && release.compatibility().acousticFormat()
                        != AcousticArtifactStore.format(store.path(map.worldTemplateId(), map.artifactRevision())))
                    throw new LobbyArtifactIntegrityException("Lobby acoustic format differs from its published contract");
                topology = store.load(map.worldTemplateId(), map.artifactRevision(), cancellation);
                var portalChunks = new java.util.HashSet<Long>();
                topology.forEachPortal(cancellation::check, portal -> {
                    var pos = portal.position();
                    portalChunks.add(net.minecraft.world.level.ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
                });
                var lobbyPlan = WorldPreparationService.planLobbyChunks(map, portalChunks);
                var navigation = store.navigationArtifacts();
                var path = net.methanium.veiled.hosting.catalogue.archive.PackagePaths.relative(root,
                    navigation.path(map.worldTemplateId(), map.artifactRevision()));
                LobbyRelease.Artifact declared = null;
                try (var inventory = installed != null ? installed.assets().inventory(cancellation)
                        : LobbyArtifactInventoryReader.inline(release.artifacts(), cancellation)) {
                    for (LobbyRelease.Artifact row; (row = inventory.next()) != null;)
                        if (row.path().equals(path)) declared = row;
                }
                if (declared == null) throw new LobbyArtifactIntegrityException("Navigation is missing from the lobby inventory");
                var expected = publication != null ? publication.navigation()
                    : LobbyReleaseStore.publishedNavigation(root, navigation, map, release.hasPinnedNavigation(),
                        release.publicationId(), release.movementProfile(), cancellation);
                var navigationPin = installed != null ? installed.assets().retain() : retainNavigationPin(publication);
                source = expected == null ? navigation.loadSource(map.worldTemplateId(), map.artifactRevision(),
                    NavigationValidationInput.from(map), navigationAccounting, cancellation::check, navigationPin, retire)
                    : navigation.loadPublishedSource(map.worldTemplateId(), map.artifactRevision(), expected,
                        cancellation::check, navigationPin, retire);
                if (release.compatibility() != null && release.compatibility().navigationFormat() != source.metadata().formatVersion()) {
                    throw new LobbyArtifactIntegrityException("Lobby navigation format differs from its published contract");
                }
                if (release.contentRequirements() != null
                        && !release.contentRequirements().navigationSemantics().equals(source.metadata().compilationSemantics())) {
                    throw new LobbyArtifactIntegrityException("Lobby navigation semantics differ from its published contract");
                }
                if (!source.metadata().contentHash().equals(declared.sha256()) || source.metadata().encodedBytes() != declared.length()) {
                    throw new LobbyArtifactIntegrityException("Navigation source differs from the lobby inventory");
                }
                return new LoadedArtifacts(topology, source, new NavigationTransferData(source, navigationWorker,
                    navigationAccounting, this::retireNavigationAfter),
                    true, releasePin, null, lobbyPlan, cartography, null);
            } catch (java.io.IOException | RuntimeException | Error failure) {
                retire.accept(new LoadedArtifacts(topology, source, null, true, releasePin, null, null, cartography, null));
                throw failure;
            }
        };
    }

    CompletableFuture<LoadedArtifacts> load(RuntimeMap runtime, MatchChunkPreparation preparation) {
        var source = sources.apply(runtime.runtimeId());
        var key = key(runtime);
        var retained = artifacts.acquire(key);
        if (retained != null) {
            preparationArtifacts.put(preparation, retained);
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_ARTIFACT_CACHE_HITS, 1);
            return CompletableFuture.completedFuture(retained.value());
        }

        var result = new CompletableFuture<LoadedArtifacts>();
        var pending = loads.get(key);
        var entry = pending == null ? new LoadEntry(key, NavigationValidationInput.from(runtime.definition()), source,
            this::retireSource) : pending;
        if (pending == null) loads.put(key, entry);
        entry.subscribers.put(preparation, result);
        subscriptions.put(preparation, entry);
        if (pending == null) submit(entry);
        return result;
    }

    void tick() {
        artifacts.retryDisposals(16);
        for (var entry : java.util.List.copyOf(loads.values())) {
            if (entry.waiting && loads.get(entry.key) == entry) submit(entry);
        }
    }

    private void submit(LoadEntry entry) {
        entry.waiting = false;
        CompletableFuture<LoadedArtifacts> loading;
        pendingDeliveries.incrementAndGet();
        try {
            loading = submitter.submit(PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> read(entry));
        } catch (RuntimeException failure) {
            pendingDeliveries.decrementAndGet();
            settledAttempt(entry, null, failure);
            return;
        }

        loading.whenComplete((data, failure) -> {
            try {
                server.execute(() -> {
                    try { settledAttempt(entry, data, failure); }
                    finally { pendingDeliveries.decrementAndGet(); }
                });
            } catch (RejectedExecutionException rejected) {
                try {
                    entry.closePin();
                } finally {
                    try { if (data != null) discardOwned(entry.key, data); }
                    finally { pendingDeliveries.decrementAndGet(); }
                }
            }
        });
    }

    private LoadedArtifacts read(LoadEntry entry) throws java.io.IOException {
        var cancellation = entry.cancellation;
        cancellation.check();
        var key = entry.key;
        var source = entry.source;
        var store = source == null ? acousticArtifacts : source.acoustics();
        var pin = entry.readPin.get();
        var acousticPin = pin == null ? null : pin.retain();
        Runnable releasePin = acousticPin == null ? null : acousticPin::close;
        AcousticTopology topology = null;
        NavigationSourceLease navigationSource = null;
        try {
            long acousticRevision = source == null ? key.revision() : source.encodedRevision(ArtifactKind.ACOUSTIC);
            topology = store.load(key.templateId(), acousticRevision, cancellation);
            var navigation = store.navigationArtifacts();
            boolean matchTemplate = source == null ? hasMatchTemplate.test(key.templateId(), key.revision())
                : source.hasMatchTemplate();
            if (topology.requiresMatchTemplate() && !matchTemplate)
                throw new IllegalStateException("Published revision is missing its required match template");
            boolean legacyAuthored = (source == null || source.publicationId() == null) && entry.input.hasPaths();
            long navigationRevision = source == null ? key.revision() : source.encodedRevision(ArtifactKind.NAVIGATION);
            if (topology.requiresNavigation() || legacyAuthored || navigation.exists(key.templateId(), navigationRevision)) {
                var expected = source == null ? null : source.navigation();
                var navigationPin = retainNavigationPin(pin);
                navigationSource = expected == null
                    ? navigation.loadSource(key.templateId(), navigationRevision, entry.input, navigationAccounting,
                        cancellation::check, navigationPin, this::retireCleanup)
                    : navigation.loadPublishedSource(key.templateId(), navigationRevision, expected,
                        cancellation::check, navigationPin, this::retireCleanup);
            }
            var transfer = navigationSource == null ? null : new NavigationTransferData(navigationSource, navigationWorker,
                navigationAccounting, this::retireNavigationAfter);
            var plan = acousticPin == null ? null : acousticPin.runtimePreparation(topology, cancellation);
            return new LoadedArtifacts(topology, navigationSource, transfer, matchTemplate, releasePin, null, null, null, plan);
        } catch (java.io.IOException | RuntimeException | Error failure) {
            discardOwned(key, new LoadedArtifacts(topology, navigationSource, null, false, releasePin, null, null, null, null));
            throw failure;
        }
    }

    private void settledAttempt(LoadEntry entry, LoadedArtifacts data, Throwable failure) {
        Throwable cause = failure;
        if (cause instanceof java.util.concurrent.CompletionException wrapped) cause = wrapped.getCause();
        if (cause instanceof RejectedExecutionException && loads.get(entry.key) == entry && !entry.subscribers.isEmpty()) {
            entry.waiting = true;
            return;
        }

        entry.closePin();
        finishLoad(entry.key, entry, data, failure);
    }

    private void finishLoad(Key key, LoadEntry entry, LoadedArtifacts data, Throwable failure) {
        boolean current = loads.remove(key, entry);
        if (!current || entry.subscribers.isEmpty()) {
            if (data != null) discardOwned(key, data);
            return;
        }

        ArtifactResidency<Key, LoadedArtifacts>.Lease owner = null;
        boolean transferred = false;
        try {
            if (data != null) {
                var weight = weight(data);
                if (failure == null && entry.subscribers.values().stream().anyMatch(result -> !result.isDone())) {
                    validate(key, data);
                    transferred = true;
                    owner = artifacts.admitOwned(key, data, weight, LoadedArtifacts::attach, data::close);
                } else {
                    transferred = true;
                    artifacts.discardOwned(key, data, weight, data::close);
                }
            }
            for (var subscriber : new IdentityHashMap<>(entry.subscribers).entrySet()) {
                var preparation = subscriber.getKey();
                var result = subscriber.getValue();
                if (!entry.subscribers.remove(preparation, result)) continue;
                subscriptions.remove(preparation, entry);
                if (result.isDone()) continue;
                if (owner == null) {
                    result.completeExceptionally(failure);
                    continue;
                }

                var lease = owner.retain();
                preparationArtifacts.put(preparation, lease);
                if (!result.complete(lease.value())) releasePreparation(preparation);
            }
        } catch (RuntimeException problem) {
            if (!transferred && data != null) discardOwned(key, data);
            entry.subscribers.forEach((preparation, result) -> {
                subscriptions.remove(preparation, entry);
                result.completeExceptionally(problem);
            });
        } finally {
            entry.subscribers.clear();
            if (owner != null) owner.close();
        }
    }

    ArtifactResidency<Key, LoadedArtifacts>.Lease retainPreparation(MatchChunkPreparation preparation) {
        return preparationArtifacts.get(preparation).retain();
    }

    LoadedArtifacts retainRuntime(RuntimeMap runtime, MatchChunkPreparation preparation) {
        var existing = runtimeArtifacts.get(runtime.runtimeId());
        if (existing != null) return existing.value();
        var lease = retainPreparation(preparation);
        runtimeArtifacts.put(runtime.runtimeId(), lease);
        return lease.value();
    }

    LoadedArtifacts retainLobby(RuntimeMap runtime, LoadedArtifacts loaded,
            net.methanium.veiled.server.lobby.bootstrap.InstalledLobby installed,
            java.util.function.Consumer<AutoCloseable> retire) {
        Key key;
        ArtifactResidency.Weight weight;
        try {
            if (installed != null && !runtime.definition().equals(installed.release().definition())) {
                throw new IllegalArgumentException("Runtime definition differs from the installed lobby");
            }
            key = installed == null ? key(runtime) : installedLobbyKey(runtime, installed, loaded);
            weight = weight(loaded);
            validate(key, loaded);
        } catch (RuntimeException | Error failure) {
            retire.accept(loaded);
            throw failure;
        }
        var existing = runtimeArtifacts.get(runtime.runtimeId());
        if (existing != null) {
            retire.accept(loaded);
            return existing.value();
        }

        var lease = artifacts.acquire(key);
        if (lease == null) lease = artifacts.admitOwned(key, loaded, weight, LoadedArtifacts::attach, loaded::close);
        else retire.accept(loaded);
        runtimeArtifacts.put(runtime.runtimeId(), lease);
        if (installed != null) artifacts.invalidate(key);
        return lease.value();
    }

    private static Key installedLobbyKey(RuntimeMap runtime, net.methanium.veiled.server.lobby.bootstrap.InstalledLobby installed,
            LoadedArtifacts loaded) {
        var namespace = "lobby:" + installed.receipt().installationId();
        if (!installed.release().hasPinnedNavigation()) return key(runtime, namespace);
        var map = runtime.definition();
        var receipt = loaded.source().validationReceipt();
        return new Key(namespace, map.worldTemplateId(), map.artifactRevision(), receipt.destinationDigest(),
            receipt.pathDefinitionDigest(), receipt.compilationFingerprint());
    }

    private void discardOwned(Key key, LoadedArtifacts loaded) {
        discardOwnedTracked(key, loaded);
    }

    private CompletableFuture<Void> discardOwnedTracked(Key key, LoadedArtifacts loaded) {
        return artifacts.discardOwnedTracked(key, loaded, weight(loaded), loaded::close);
    }

    private static ArtifactResidency.Weight weight(LoadedArtifacts loaded) {
        var topology = loaded.topology();
        long decoded = topology == null ? 0 : topology.estimatedMetadataBytes() + topology.residentAllowance();
        var plan = loaded.runtimePreparation();
        if (plan != null) {
            decoded += 64L * plan.positions().houseRooms().size() + 1024L * plan.portals().entrances().size()
                + 128L * plan.portals().entranceRooms().size();
            if (plan.boundary() != null) decoded += plan.boundary().estimatedBytes();
        }
        var navigation = loaded.navigation();
        long metadataBytes = navigation == null ? 0 : 160L + 32L * navigation.metadata().portals().size();
        return new ArtifactResidency.Weight(0, decoded + metadataBytes);
    }

    private static void validate(Key key, LoadedArtifacts loaded) {
        if (loaded.source() != null) {
            var receipt = loaded.source().validationReceipt();
            if (!receipt.destinationDigest().equals(key.destinationDigest()) || !receipt.pathDefinitionDigest().equals(key.pathDigest())
                    || !receipt.compilationFingerprint().equals(key.compilationFingerprint()))
                throw new IllegalArgumentException("Navigation inputs changed during preparation");
        }
    }

    void releaseRuntime(String runtimeId) {
        var source = sources.apply(runtimeId);
        if (source != null && source.publicationId() != null) {
            artifacts.invalidateMatching(key -> key.namespace().equals(source.namespace()));
        }
        var retained = runtimeArtifacts.remove(runtimeId);
        if (retained != null) retained.close();
    }

    void releasePreparation(MatchChunkPreparation preparation) {
        var pending = subscriptions.remove(preparation);
        if (pending != null) {
            pending.subscribers.remove(preparation).cancel(false);
            if (pending.subscribers.isEmpty() && loads.remove(pending.key, pending)) cancel(pending);
        }
        var retained = preparationArtifacts.remove(preparation);
        if (retained != null) retained.close();
    }

    void invalidate(String templateId, long revision) {
        java.util.function.Predicate<Key> matches = key -> key.namespace().equals("editable")
            && key.templateId().equals(templateId) && key.revision() == revision;
        artifacts.invalidateMatching(matches);
        for (var key : java.util.List.copyOf(loads.keySet())) {
            if (matches.test(key)) discard(loads.remove(key));
        }
    }

    void clear() {
        runtimeArtifacts.values().forEach(ArtifactResidency.Lease::close);
        runtimeArtifacts.clear();
        preparationArtifacts.values().forEach(ArtifactResidency.Lease::close);
        preparationArtifacts.clear();
        var pending = java.util.List.copyOf(loads.values());
        loads.clear();
        pending.forEach(this::discard);
        artifacts.clear();
    }

    private void discard(LoadEntry entry) {
        for (var preparation : java.util.List.copyOf(entry.subscribers.keySet())) releasePreparation(preparation);
        cancel(entry);
    }

    private static void cancel(LoadEntry entry) {
        entry.cancellation.request();
        if (entry.waiting) entry.closePin();
    }

    private Key key(RuntimeMap runtime) {
        var source = sources.apply(runtime.runtimeId());
        if (source == null) return key(runtime, "editable");
        var navigation = source.navigation();
        if (navigation == null) return key(runtime, source.namespace());

        var definition = runtime.definition();
        var input = navigation.identity();
        return new Key(source.namespace(), definition.worldTemplateId(), definition.artifactRevision(), input.destinationDigest(),
            input.pathDigest(), input.compilationFingerprint());
    }

    private static Key key(RuntimeMap runtime, String namespace) {
        var definition = runtime.definition();
        var input = NavigationValidationInput.from(definition);
        return new Key(namespace, definition.worldTemplateId(), definition.artifactRevision(),
            NavigationValidationReceipt.digestDestinations(input.destinations()), input.pathDigest(), input.compilationFingerprint());
    }
}
