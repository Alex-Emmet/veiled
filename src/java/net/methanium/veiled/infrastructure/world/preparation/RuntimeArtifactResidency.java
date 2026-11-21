package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;

final class RuntimeArtifactResidency {
    interface Submitter {
        <T> CompletableFuture<T> submit(PerformanceStage stage, Callable<T> operation);
    }

    record LoadedArtifacts(AcousticTopology topology, NavigationTransferData navigation, boolean matchTemplate) {}
    private record Key(String namespace, String templateId, long revision) {}

    private final DynamicDimensionBackend backend;
    private final AcousticArtifactStore acousticArtifacts;
    private final Submitter submitter;
    private final Executor server;
    private final Function<String, ResolvedMatchSource> sources;
    private final ArtifactResidency<Key, LoadedArtifacts> artifacts;
    private final Map<String, ArtifactResidency<Key, LoadedArtifacts>.Lease> runtimeArtifacts = new HashMap<>();
    private final Map<MatchChunkPreparation, ArtifactResidency<Key, LoadedArtifacts>.Lease> preparationArtifacts = new java.util.IdentityHashMap<>();
    private final Map<Key, CompletableFuture<LoadedArtifacts>> loads = new HashMap<>();

    RuntimeArtifactResidency(long retentionBytes, DynamicDimensionBackend backend, AcousticArtifactStore acousticArtifacts,
            Submitter submitter, Executor server, Function<String, ResolvedMatchSource> sources) {
        this.backend = backend;
        this.acousticArtifacts = acousticArtifacts;
        this.submitter = submitter;
        this.server = server;
        this.sources = sources;
        this.artifacts = new ArtifactResidency<>(retentionBytes);
    }

    ArtifactResidency.Status status() { return artifacts.status(); }
    int loadCount() { return loads.size(); }

    Callable<LoadedArtifacts> lobbyRead(net.methanium.veiled.server.lobby.LobbyRelease release,
            net.methanium.veiled.server.lobby.bootstrap.InstalledLobby installed) {
        var store = installed == null ? acousticArtifacts : installed.assets().acoustics();
        var root = installed == null ? acousticArtifacts.worldRoot() : installed.assets().worldRoot();
        return () -> {
            net.methanium.veiled.server.lobby.LobbyReleaseStore.verifyFiles(root, release);
            var map = release.definition();
            net.methanium.veiled.tutorial.TutorialLessonRegistry.validate(map);
            var topology = store.load(map.worldTemplateId(), map.artifactRevision());
            var navigation = new NavigationTransferData(
                store.navigationArtifacts().loadArtifact(map.worldTemplateId(), map.artifactRevision()));
            net.methanium.veiled.infrastructure.navigation.graph.NavigationGraphValidator.validateDestinations(
                navigation.graph(), net.methanium.veiled.map.spatial.SpatialDestinations.required(map));
            return new LoadedArtifacts(topology, navigation, true);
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
        var pending = loads.get(key);
        if (pending != null) return pending;
        // Each read owns its source until the read future completes, even after cancellation.
        var readPin = source == null ? null : source.retain();
        CompletableFuture<LoadedArtifacts> loading;
        try {
            loading = submitter.submit(PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> {
                var store = source == null ? acousticArtifacts : source.acoustics();
                var topology = store.load(key.templateId(), key.revision());
                var navigation = store.navigationArtifacts();
                boolean matchTemplate = source == null ? backend.hasMatchTemplate(key.templateId(), key.revision())
                    : source.templates().matchVariants().exists(key.templateId(), key.revision());
                if (topology.requiresMatchTemplate() && !matchTemplate)
                    throw new IllegalStateException("Published revision is missing its required match template");
                if (topology.requiresNavigation() || navigation.exists(key.templateId(), key.revision())) {
                    var artifact = navigation.loadArtifact(key.templateId(), key.revision());
                    return new LoadedArtifacts(topology.withNavigation(artifact.graph()),
                        new NavigationTransferData(artifact), matchTemplate);
                }
                return new LoadedArtifacts(topology, null, matchTemplate);
            });
        } catch (RuntimeException failure) {
            if (readPin != null) readPin.close();
            throw failure;
        }
        var owned = loading.whenComplete((ignored, failure) -> { if (readPin != null) readPin.close(); });
        loads.put(key, owned);
        owned.whenCompleteAsync((ignored, failure) -> loads.remove(key, owned), server);
        return owned;
    }

    LoadedArtifacts retainRuntime(RuntimeMap runtime, LoadedArtifacts loaded) {
        return retainRuntime(runtime, loaded, key(runtime));
    }

    LoadedArtifacts retainLobby(RuntimeMap runtime, LoadedArtifacts loaded,
            net.methanium.veiled.server.lobby.bootstrap.InstalledLobby installed) {
        var key = installed == null ? key(runtime) : new Key("lobby:" + installed.receipt().installationId(),
            runtime.definition().worldTemplateId(), runtime.definition().artifactRevision());
        return retainRuntime(runtime, loaded, key);
    }

    private LoadedArtifacts retainRuntime(RuntimeMap runtime, LoadedArtifacts loaded, Key key) {
        var existing = runtimeArtifacts.get(runtime.runtimeId());
        if (existing != null) return existing.value();
        var topology = loaded.topology();
        long cells = topology.grid().cellCount();
        long decoded = Math.addExact(cells * (Byte.BYTES + Integer.BYTES),
            topology.portals().size() * 160L + topology.roomBorderPositions().size() * 32L);
        var graph = loaded.navigation() == null ? topology.navigation() : loaded.navigation().graph();
        if (graph != null) decoded += graph.nodes().size() * 96L
            + graph.adjacency().stream().mapToLong(edges -> 24L + edges.size() * 48L).sum() + graph.portals().size() * 32L;
        var lease = artifacts.admit(key, loaded, new ArtifactResidency.Weight(
            loaded.navigation() == null ? 0 : loaded.navigation().length(), decoded),
            (data, retain) -> new LoadedArtifacts(data.topology(), data.navigation() == null ? null
                : data.navigation().withOwnership(retain), data.matchTemplate()));
        runtimeArtifacts.put(runtime.runtimeId(), lease);
        return lease.value();
    }

    void releaseRuntime(String runtimeId) {
        var retained = runtimeArtifacts.get(runtimeId);
        if (retained == null) return;
        retained.close();
        runtimeArtifacts.remove(runtimeId, retained);
    }

    void releasePreparation(MatchChunkPreparation preparation) {
        var retained = preparationArtifacts.get(preparation);
        if (retained == null) return;
        retained.close();
        preparationArtifacts.remove(preparation, retained);
    }

    void invalidate(String templateId, long revision) {
        artifacts.invalidate(new Key("editable", templateId, revision));
    }

    void clear() {
        runtimeArtifacts.values().forEach(ArtifactResidency.Lease::close);
        runtimeArtifacts.clear();
        preparationArtifacts.values().forEach(ArtifactResidency.Lease::close);
        preparationArtifacts.clear();
        artifacts.clear();
        loads.clear();
    }

    private Key key(RuntimeMap runtime) {
        var source = sources.apply(runtime.runtimeId());
        return new Key(source == null ? "editable" : source.namespace(),
            runtime.definition().worldTemplateId(), runtime.definition().artifactRevision());
    }
}
