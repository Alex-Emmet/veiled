package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiPredicate;
import java.util.function.Function;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.LoadedNavigationArtifact;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAdmission;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.map.runtime.RuntimeMap;

final class RuntimeArtifactResidency {
    interface Submitter {
        <T> CompletableFuture<T> submit(PerformanceStage stage, Callable<T> operation);
    }

    record LoadedArtifacts(AcousticTopology topology, LoadedNavigationArtifact artifact,
            NavigationTransferData navigation, boolean matchTemplate) implements AutoCloseable {
        @Override public void close() { if (artifact != null) artifact.close(); }
    }

    private record Key(String namespace, String templateId, long revision) {}

    private static final class LoadEntry {
        final CompletableFuture<LoadedArtifacts> loading;
        final Map<MatchChunkPreparation, CompletableFuture<LoadedArtifacts>> subscribers = new IdentityHashMap<>();

        LoadEntry(CompletableFuture<LoadedArtifacts> loading) {
            this.loading = loading;
        }
    }

    private final BiPredicate<String, Long> hasMatchTemplate;
    private final AcousticArtifactStore acousticArtifacts;
    private final Submitter submitter;
    private final Executor server;
    private final Function<String, ResolvedMatchSource> sources;
    private final ArtifactResidency<Key, LoadedArtifacts> artifacts;
    private final Runnable evictOptional;
    private final Map<String, ArtifactResidency<Key, LoadedArtifacts>.Lease> runtimeArtifacts = new HashMap<>();
    private final Map<MatchChunkPreparation, ArtifactResidency<Key, LoadedArtifacts>.Lease> preparationArtifacts = new IdentityHashMap<>();
    private final Map<MatchChunkPreparation, LoadEntry> subscriptions = new IdentityHashMap<>();
    private final Map<Key, LoadEntry> loads = new HashMap<>();

    RuntimeArtifactResidency(long retentionBytes, BiPredicate<String, Long> hasMatchTemplate, AcousticArtifactStore acousticArtifacts,
            Submitter submitter, Executor server, Function<String, ResolvedMatchSource> sources) {
        this.hasMatchTemplate = hasMatchTemplate;
        this.acousticArtifacts = acousticArtifacts;
        this.submitter = submitter;
        this.server = server;
        this.sources = sources;
        this.artifacts = new ArtifactResidency<>(retentionBytes, 2_000_000);
        evictOptional = artifacts::evictOptional;
        NavigationAdmission.SERVER.registerOptionalEvictor(evictOptional);
    }

    ArtifactResidency.Status status() { return artifacts.status(); }
    int loadCount() { return loads.size(); }

    Callable<LoadedArtifacts> lobbyRead(net.methanium.veiled.server.lobby.LobbyRelease release,
            net.methanium.veiled.server.lobby.bootstrap.InstalledLobby installed,
            net.methanium.veiled.infrastructure.world.storage.IoCancellation cancellation) {
        var store = installed == null ? acousticArtifacts : installed.assets().acoustics();
        var root = installed == null ? acousticArtifacts.worldRoot() : installed.assets().worldRoot();
        return () -> {
            cancellation.check();
            net.methanium.veiled.server.lobby.LobbyReleaseStore.verifyFiles(root, release, cancellation);
            var map = release.definition();
            net.methanium.veiled.tutorial.TutorialLessonRegistry.validate(map);
            var topology = store.load(map.worldTemplateId(), map.artifactRevision(), cancellation);
            var artifact = store.navigationArtifacts().loadArtifact(map.worldTemplateId(), map.artifactRevision(), cancellation);
            try {
                artifact.validateDestinations(net.methanium.veiled.map.spatial.SpatialDestinations.required(map), cancellation::check);
                cancellation.check();
                return new LoadedArtifacts(topology, artifact, new NavigationTransferData(artifact), true);
            } catch (Throwable failure) {
                net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(artifact, failure);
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
        if (pending != null) {
            pending.subscribers.put(preparation, result);
            subscriptions.put(preparation, pending);
            return result;
        }

        var readPin = source == null ? null : source.retain();
        CompletableFuture<LoadedArtifacts> loading;
        try {
            loading = submitter.submit(PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> {
                var store = source == null ? acousticArtifacts : source.acoustics();
                var topology = store.load(key.templateId(), key.revision());
                var navigation = store.navigationArtifacts();
                boolean matchTemplate = source == null ? hasMatchTemplate.test(key.templateId(), key.revision())
                    : source.templates().matchVariants().exists(key.templateId(), key.revision());
                if (topology.requiresMatchTemplate() && !matchTemplate)
                    throw new IllegalStateException("Published revision is missing its required match template");
                if (topology.requiresNavigation() || navigation.exists(key.templateId(), key.revision())) {
                    var artifact = navigation.loadArtifact(key.templateId(), key.revision());
                    return new LoadedArtifacts(topology, artifact, new NavigationTransferData(artifact), matchTemplate);
                }
                return new LoadedArtifacts(topology, null, null, matchTemplate);
            });
        } catch (RuntimeException failure) {
            if (readPin != null) readPin.close();
            throw failure;
        }

        var entry = new LoadEntry(loading);
        loads.put(key, entry);
        entry.subscribers.put(preparation, result);
        subscriptions.put(preparation, entry);
        loading.whenComplete((data, failure) -> {
            try {
                if (readPin != null) readPin.close();
            } finally {
                server.execute(() -> finishLoad(key, entry, data, failure));
            }
        });
        return result;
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
        var key = installed == null ? key(runtime) : new Key("lobby:" + installed.receipt().installationId(),
            runtime.definition().worldTemplateId(), runtime.definition().artifactRevision());
        var existing = runtimeArtifacts.get(runtime.runtimeId());
        if (existing != null) {
            loaded.close();
            return existing.value();
        }

        var lease = admit(key, loaded);
        runtimeArtifacts.put(runtime.runtimeId(), lease);
        return lease.value();
    }

    private ArtifactResidency<Key, LoadedArtifacts>.Lease admit(Key key, LoadedArtifacts loaded) {
        var topology = loaded.topology();
        long decoded = topology.grid().cellCount() * (long) (Byte.BYTES + Integer.BYTES)
            + topology.portals().size() * 160L + topology.roomBorderPositions().size() * 32L;
        var artifact = loaded.artifact();
        return artifacts.admit(key, loaded, new ArtifactResidency.Weight(artifact == null ? 0 : artifact.length(), decoded,
            artifact == null ? 0 : artifact.shape().estimatedGraphBytes(), artifact == null ? 0 : artifact.retainedUnits()),
            (data, retain) -> new LoadedArtifacts(data.topology(), data.artifact(), data.navigation() == null ? null
                : data.navigation().withOwnership(retain), data.matchTemplate()), loaded::close);
    }

    void releaseRuntime(String runtimeId) {
        var retained = runtimeArtifacts.remove(runtimeId);
        if (retained != null) retained.close();
    }

    void releasePreparation(MatchChunkPreparation preparation) {
        var pending = subscriptions.remove(preparation);
        if (pending != null) pending.subscribers.remove(preparation).cancel(false);
        var retained = preparationArtifacts.remove(preparation);
        if (retained != null) retained.close();
    }

    void invalidate(String templateId, long revision) {
        var key = new Key("editable", templateId, revision);
        artifacts.invalidate(key);
        var obsolete = loads.remove(key);
        if (obsolete != null) discard(obsolete);
    }

    void clear() {
        NavigationAdmission.SERVER.unregisterOptionalEvictor(evictOptional);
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
        entry.loading.thenAccept(LoadedArtifacts::close);
    }

    private Key key(RuntimeMap runtime) {
        var source = sources.apply(runtime.runtimeId());
        return new Key(source == null ? "editable" : source.namespace(),
            runtime.definition().worldTemplateId(), runtime.definition().artifactRevision());
    }
}
