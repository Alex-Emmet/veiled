package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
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
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;
import net.methanium.veiled.server.lobby.LobbyArtifactIntegrityException;
import net.methanium.veiled.server.lobby.LobbyCartographyArchive;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;

final class RuntimeArtifactResidency {
    interface Submitter {
        <T> CompletableFuture<T> submit(PerformanceStage stage, Callable<T> operation);
    }

    record LoadedArtifacts(AcousticTopology topology, NavigationSourceLease source,
            NavigationTransferData navigation, boolean matchTemplate, Runnable acousticPin,
            Supplier<AutoCloseable> retain, LobbyChunkPlan lobbyPlan, CartographyArchive.Opened cartography) implements AutoCloseable {
        LoadedArtifacts attach(Supplier<AutoCloseable> retain) {
            return new LoadedArtifacts(topology, source, navigation, matchTemplate, acousticPin, retain, lobbyPlan, cartography);
        }

        @Override public void close() {
            try (java.io.Closeable pin = acousticPin == null ? null : acousticPin::run;
                    var acoustic = topology; var archive = cartography; var navigation = source) {
            } catch (java.io.IOException failure) {
                throw new java.io.UncheckedIOException(failure);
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
        boolean waiting = true;

        LoadEntry(Key key, NavigationValidationInput input, ResolvedMatchSource source) {
            this.key = key;
            this.input = input;
            this.source = source;
            readPin = new AtomicReference<>(source == null ? null : source.retain());
        }

        Throwable closePin(Throwable failure) {
            var pin = readPin.getAndSet(null);
            if (pin == null) return failure;
            try {
                pin.close();
            } catch (RuntimeException cleanup) {
                if (failure == null) return cleanup;
                if (failure != cleanup) failure.addSuppressed(cleanup);
            }
            return failure;
        }
    }

    private final BiPredicate<String, Long> hasMatchTemplate;
    private final AcousticArtifactStore acousticArtifacts;
    private final Submitter submitter;
    private final WorldIoExecutor navigationWorker;
    private final Executor server;
    private final Function<String, ResolvedMatchSource> sources;
    private final ArtifactResidency<Key, LoadedArtifacts> artifacts;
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
        this.artifacts = new ArtifactResidency<>(retentionBytes, 2_000_000);
    }

    ArtifactResidency.Status status() { return artifacts.status(); }
    NavigationAccounting.Usage navigationUsage() { return navigationAccounting.usage(); }
    int loadCount() { return loads.size(); }

    Callable<LoadedArtifacts> lobbyRead(net.methanium.veiled.server.lobby.LobbyRelease release,
            net.methanium.veiled.server.lobby.bootstrap.InstalledLobby installed,
            net.methanium.veiled.infrastructure.world.storage.IoCancellation cancellation) {
        var store = installed == null ? acousticArtifacts : installed.assets().acoustics();
        var root = installed == null ? acousticArtifacts.worldRoot() : installed.assets().worldRoot();
        return () -> {
            cancellation.check();
            var pin = installed == null ? null : installed.assets().retain();
            boolean adopted = false;
            AcousticTopology topology = null;
            CartographyArchive.Opened cartography = null;
            try {
                LobbyReleaseStore.verifyFiles(root, release, cancellation);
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
                var declared = release.artifacts().stream().filter(artifact -> artifact.path().equals(path)).findFirst()
                    .orElseThrow(() -> new LobbyArtifactIntegrityException("Navigation is missing from the lobby inventory"));
                var expected = LobbyReleaseStore.publishedNavigation(root, navigation, map, release.hasPinnedNavigation(),
                    release.publicationId(), release.movementProfile(), cancellation);
                var navigationPin = installed == null ? null : installed.assets().retain();
                var source = expected == null ? navigation.loadSource(map.worldTemplateId(), map.artifactRevision(),
                    NavigationValidationInput.from(map), navigationAccounting, cancellation::check, navigationPin)
                    : navigation.loadPublishedSource(map.worldTemplateId(), map.artifactRevision(), expected,
                        cancellation::check, navigationPin);
                if (release.compatibility() != null && release.compatibility().navigationFormat() != source.metadata().formatVersion()) {
                    source.close();
                    throw new LobbyArtifactIntegrityException("Lobby navigation format differs from its published contract");
                }
                if (release.contentRequirements() != null
                        && !release.contentRequirements().navigationSemantics().equals(source.metadata().compilationSemantics())) {
                    source.close();
                    throw new LobbyArtifactIntegrityException("Lobby navigation semantics differ from its published contract");
                }
                if (!source.metadata().contentHash().equals(declared.sha256()) || source.metadata().encodedBytes() != declared.length()) {
                    source.close();
                    throw new LobbyArtifactIntegrityException("Navigation source differs from the lobby inventory");
                }
                adopted = true;
                return new LoadedArtifacts(topology, source, new NavigationTransferData(source, navigationWorker, navigationAccounting),
                    true, pin == null ? null : pin::close, null, lobbyPlan, cartography);
            } finally {
                if (!adopted) {
                    try (pin; var acoustic = topology; var archive = cartography) {}
                }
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
        var entry = pending == null ? new LoadEntry(key, NavigationValidationInput.from(runtime.definition()), source) : pending;
        if (pending == null) loads.put(key, entry);
        entry.subscribers.put(preparation, result);
        subscriptions.put(preparation, entry);
        if (pending == null) submit(entry);
        return result;
    }

    void tick() {
        for (var entry : java.util.List.copyOf(loads.values())) {
            if (entry.waiting && loads.get(entry.key) == entry) submit(entry);
        }
    }

    private void submit(LoadEntry entry) {
        entry.waiting = false;
        CompletableFuture<LoadedArtifacts> loading;
        try {
            loading = submitter.submit(PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> read(entry));
        } catch (RuntimeException failure) {
            settledAttempt(entry, null, failure);
            return;
        }

        loading.whenComplete((data, failure) -> {
            try {
                server.execute(() -> settledAttempt(entry, data, failure));
            } catch (RejectedExecutionException rejected) {
                try {
                    closeAbandonedPin(entry);
                } finally {
                    if (data != null) data.close();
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
        var topology = store.load(key.templateId(), key.revision(), cancellation);
        var pin = entry.readPin.get();
        try {
            var navigation = store.navigationArtifacts();
            boolean matchTemplate = source == null ? hasMatchTemplate.test(key.templateId(), key.revision())
                : source.hasMatchTemplate();
            if (topology.requiresMatchTemplate() && !matchTemplate)
                throw new IllegalStateException("Published revision is missing its required match template");
            boolean legacyAuthored = (source == null || source.publicationId() == null) && entry.input.hasPaths();
            if (topology.requiresNavigation() || legacyAuthored || navigation.exists(key.templateId(), key.revision())) {
                var expected = source == null ? null : source.navigation();
                var navigationPin = pin == null ? null : pin.retain();
                var navigationSource = expected == null
                    ? navigation.loadSource(key.templateId(), key.revision(), entry.input, navigationAccounting, cancellation::check, navigationPin)
                    : navigation.loadPublishedSource(key.templateId(), key.revision(), expected, cancellation::check, navigationPin);
                var acousticPin = pin == null ? null : pin.retain();
                return new LoadedArtifacts(topology, navigationSource,
                    new NavigationTransferData(navigationSource, navigationWorker, navigationAccounting), matchTemplate,
                    acousticPin == null ? null : acousticPin::close, null, null, null);
            }
            var acousticPin = pin == null ? null : pin.retain();
            return new LoadedArtifacts(topology, null, null, matchTemplate, acousticPin == null ? null : acousticPin::close, null, null, null);
        } catch (java.io.IOException | RuntimeException | Error failure) {
            net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(topology, failure);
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

        finishLoad(entry.key, entry, data, entry.closePin(failure));
    }

    private void finishLoad(Key key, LoadEntry entry, LoadedArtifacts data, Throwable failure) {
        boolean current = loads.remove(key, entry);
        if (!current || entry.subscribers.isEmpty()) {
            if (data != null) data.close();
            return;
        }

        ArtifactResidency<Key, LoadedArtifacts>.Lease owner = null;
        try {
            if (failure == null && entry.subscribers.values().stream().anyMatch(result -> !result.isDone())) owner = admit(key, data);
            else if (data != null) data.close();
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
            if (owner == null && data != null) data.close();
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
            net.methanium.veiled.server.lobby.bootstrap.InstalledLobby installed) {
        if (installed != null && !runtime.definition().equals(installed.release().definition())) {
            loaded.close();
            throw new IllegalArgumentException("Runtime definition differs from the installed lobby");
        }
        var key = installed == null ? key(runtime) : installedLobbyKey(runtime, installed, loaded);
        var existing = runtimeArtifacts.get(runtime.runtimeId());
        if (existing != null) {
            loaded.close();
            return existing.value();
        }

        var lease = admit(key, loaded);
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

    private ArtifactResidency<Key, LoadedArtifacts>.Lease admit(Key key, LoadedArtifacts loaded) {
        var topology = loaded.topology();
        long decoded = topology.estimatedMetadataBytes() + topology.residentAllowance();
        var navigation = loaded.navigation();
        if (loaded.source() != null) {
            var receipt = loaded.source().validationReceipt();
            if (!receipt.destinationDigest().equals(key.destinationDigest()) || !receipt.pathDefinitionDigest().equals(key.pathDigest())
                    || !receipt.compilationFingerprint().equals(key.compilationFingerprint()))
                throw new IllegalArgumentException("Navigation inputs changed during preparation");
        }
        long metadataBytes = navigation == null ? 0 : 160L + 32L * navigation.metadata().portals().size();
        return artifacts.admit(key, loaded, new ArtifactResidency.Weight(0, decoded + metadataBytes),
            LoadedArtifacts::attach, loaded::close);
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
        if (entry.waiting) closeAbandonedPin(entry);
    }

    private static void closeAbandonedPin(LoadEntry entry) {
        var cleanup = entry.closePin(null);
        if (cleanup != null) {
            net.methanium.veiled.Veiled.LOGGER.warn("Abandoned artifact source cleanup failed", cleanup);
        }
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
