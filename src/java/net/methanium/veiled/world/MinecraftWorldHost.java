package net.methanium.veiled.world;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.CircularPlayArea;
import net.methanium.veiled.map.RuntimeMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

public final class MinecraftWorldHost implements WorldHost {
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final VeiledWorldConfig config;
    private final Map<String, WorldLease> leases = new HashMap<>();

    public MinecraftWorldHost(MinecraftServer server, DynamicDimensionBackend backend, VeiledWorldConfig config) {
        this.server = server;
        this.backend = backend;
        this.config = config;
    }

    @Override
    public WorldLocation lobby() {
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, Identifier.parse(config.lobbyLevelId()));
        ServerLevel level = server.getLevel(key);
        if (level == null) throw new IllegalStateException("Permanent lobby level is not loaded: " + config.lobbyLevelId());
        return new WorldLocation(level, config.lobbySpawn());
    }

    @Override
    public WorldState templateState(MapDefinition map) {
        return backend.state(map.worldTemplateId());
    }

    @Override
    public CompletableFuture<RuntimeMap> createMatchWorld(MapDefinition map, MatchId matchId) {
        String runtimeId = "match_" + matchId.value().toString().replace("-", "") + "_" + safeId(map.id());
        return acquire(runtimeId, WorldPurpose.MATCH, map)
            .thenApply(level -> new RuntimeMap(map, runtimeId, level));
    }

    @Override
    public CompletableFuture<RuntimeMap> createEditorWorld(MapDefinition map, UUID editor) {
        String runtimeId = "editor_" + editor.toString().replace("-", "") + "_" + safeId(map.id())
            + "_" + UUID.randomUUID().toString().replace("-", "");
        return acquire(runtimeId, WorldPurpose.EDIT, map)
            .thenApply(level -> new RuntimeMap(map, runtimeId, level));
    }

    @Override
    public CompletableFuture<RuntimeMap> createNewEditorWorld(String templateId, UUID editor) {
        String runtimeId = "newmap_" + editor.toString().replace("-", "") + "_" + safeId(templateId)
            + "_" + UUID.randomUUID().toString().replace("-", "");
        MapDefinition draft = new MapDefinition(MapDefinition.CURRENT_SCHEMA, templateId, templateId,
            templateId, new CircularPlayArea(config.lobbySpawn().x(), config.lobbySpawn().z(), 32),
            config.lobbySpawn(), config.lobbySpawn(), java.util.List.of(), java.util.List.of(), 0L);
        return backend.cloneWorld(config.lobbyLevelId(), runtimeId).thenApply(level -> {
            leases.put(runtimeId, new WorldLease(runtimeId, WorldPurpose.EDIT, level));
            return new RuntimeMap(draft, runtimeId, level);
        });
    }

    @Override
    public CompletableFuture<Void> publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition) {
        requireLease(editorWorld.runtimeId());
        if (definition.worldTemplateId().equals(config.lobbyLevelId())) return CompletableFuture.failedFuture(
            new IllegalStateException("The permanent lobby dimension cannot be a map template"));
        return backend.saveWorld(editorWorld.runtimeId())
            .thenCompose(ignored -> backend.replaceWorld(definition.worldTemplateId(), editorWorld.runtimeId()));
    }

    @Override
    public CompletableFuture<Void> release(RuntimeMap runtimeMap) {
        WorldLease lease = requireLease(runtimeMap.runtimeId());
        if (!lease.level().players().isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "Runtime world still has players: " + runtimeMap.runtimeId()));
        }
        return backend.saveWorld(lease.id())
            .thenCompose(ignored -> backend.deleteWorld(lease.id()))
            .thenRun(() -> leases.remove(lease.id(), lease));
    }

    private CompletableFuture<ServerLevel> acquire(String id, WorldPurpose purpose, MapDefinition map) {
        if (leases.containsKey(id)) return CompletableFuture.failedFuture(
            new IllegalStateException("World already leased: " + id));
        return backend.cloneWorld(map.worldTemplateId(), id).thenApply(level -> {
            leases.put(id, new WorldLease(id, purpose, level));
            return level;
        });
    }

    private WorldLease requireLease(String id) {
        WorldLease lease = leases.get(id);
        if (lease == null) throw new IllegalStateException("No world lease: " + id);
        return lease;
    }

    private static String safeId(String value) {
        return value.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
    }
}
