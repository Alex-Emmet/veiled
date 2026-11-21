package net.methanium.veiled.infrastructure.world.hosting;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;

/** Owns match creation and the source pin transferred with each runtime. */
public final class MatchWorldOwner {
    @FunctionalInterface public interface Acquire {
        CompletableFuture<RuntimeMap> create(String id, MapDefinition definition, WorldSource source);
    }
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final RuntimeLeaseRegistry leases;
    private final Map<String, ResolvedMatchSource> sources;
    private final Map<MatchId, String> creations = new java.util.HashMap<>();
    private final Acquire acquire;

    public MatchWorldOwner(MinecraftServer server, DynamicDimensionBackend backend, RuntimeLeaseRegistry leases,
            Map<String, ResolvedMatchSource> sources, Acquire acquire) {
        this.server = server; this.backend = backend; this.leases = leases; this.sources = sources; this.acquire = acquire;
    }
    public CompletableFuture<RuntimeMap> create(MapDefinition definition, MatchId matchId) {
        return create(definition, matchId, null);
    }
    // Consumes source on entry, including rejected creation.
    public CompletableFuture<RuntimeMap> create(ResolvedMatchSource source, MatchId matchId) {
        Objects.requireNonNull(source);
        MapDefinition definition;
        try { definition = source.definition(); }
        catch (RuntimeException | Error failure) {
            net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(source, failure);
            throw failure;
        }
        return create(definition, matchId, source);
    }
    private CompletableFuture<RuntimeMap> create(MapDefinition map, MatchId matchId, ResolvedMatchSource source) {
        if (matchId == null || map.kind() != MapKind.MATCH) {
            if (source != null) source.close();
            if (matchId == null) throw new NullPointerException("matchId");
            throw new IllegalArgumentException("Match map required");
        }
        String id = "match_" + matchId.value().toString().replace("-", "") + "_"
            + map.id().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        if (creations.containsKey(matchId) || leases.contains(id)) {
            if (source != null) source.close();
            throw new IllegalStateException("Match runtime already exists");
        }
        if (source != null) sources.put(id, source);
        creations.put(matchId, id);
        try {
            return acquire.create(id, map, new WorldSource.Template(map.worldTemplateId(), map.artifactRevision(), false,
                source == null ? backend.hasMatchTemplate(map.worldTemplateId(), map.artifactRevision())
                    : source.templates().matchVariants().exists(map.worldTemplateId(), map.artifactRevision()),
                source == null ? null : source.templates())).whenCompleteAsync((ignored, failure) -> {
                    creations.remove(matchId);
                    if (failure != null) releaseSource(id);
                }, server);
        } catch (RuntimeException | Error failure) {
            creations.remove(matchId);
            try { releaseSource(id); }
            catch (RuntimeException cleanup) { if (cleanup != failure) failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    public void cancel(MatchId id) {
        var runtime = creations.get(id);
        if (runtime != null) backend.cancelClone(runtime);
    }
    public void cancelAll() { for (var runtime : java.util.List.copyOf(creations.values())) backend.cancelClone(runtime); }
    public void releaseSource(String id) {
        var source = sources.get(id);
        if (source == null) return;
        source.close();
        sources.remove(id, source);
    }
}
