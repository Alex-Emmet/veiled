package net.methanium.veiled.infrastructure.world.preparation;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldLifecycleOwnership;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

final class SpatialWorldOwner {
    private final MinecraftServer server;
    private final RuntimeLeaseRegistry leases;
    private final RuntimePreparationCoordinator preparations;
    private final RuntimeCreator creator;
    private final InstalledLobby installedPrimary;
    private final Path publicationStaging;
    private final Map<SpatialContextId, RuntimeCreation> lobbyCreations = new HashMap<>();

    SpatialWorldOwner(MinecraftServer server, RuntimeLeaseRegistry leases, RuntimePreparationCoordinator preparations,
            RuntimeCreator creator, InstalledLobby installedPrimary, Path publicationStaging) {
        this.server = server;
        this.leases = leases;
        this.preparations = preparations;
        this.creator = creator;
        this.installedPrimary = installedPrimary;
        this.publicationStaging = publicationStaging;
    }

    RuntimeMap bindPrimaryLobby(InstalledLobby installed, SpatialContextId context) {
        requireInstallation(installed);
        var level = server.overworld();
        if (level == null || !level.dimension().equals(Level.OVERWORLD) || server.getLevel(Level.OVERWORLD) != level)
            throw new IllegalStateException("Primary level is unavailable");

        var map = installedPrimary.release().definition();
        if (map.kind() != MapKind.LOBBY) throw new IllegalArgumentException("Lobby definition required");
        if (!map.verticalBounds().equals(map.verticalBounds().clampedTo(level.getMinY(), level.getMaxY())))
            throw new IllegalArgumentException("Lobby bounds exceed primary level");
        var id = "primary_lobby_" + context.value().toString().replace("-", "");
        leases.install(new WorldLease(id, WorldPurpose.LOBBY, context.value(), map.worldTemplateId(), level,
            WorldLifecycleOwnership.SERVER_PRIMARY));
        return new RuntimeMap(map, id, level, WorldPurpose.LOBBY);
    }

    OwnedSpatialPreparation prepareInstalledLobby(RuntimeMap runtime, InstalledLobby installed, VoiceContributionSink sink,
            LongSupplier clock) {
        requireInstallation(installed);
        var lease = leases.require(runtime, WorldPurpose.LOBBY);
        if (lease.ownership() != WorldLifecycleOwnership.SERVER_PRIMARY)
            throw new IllegalArgumentException("Installed preparation requires a primary lobby binding");
        return preparations.prepareSpatialWorld(runtime, installedPrimary.release(), installedPrimary,
            new SpatialContextId(lease.owner()), sink, clock);
    }

    private void requireInstallation(InstalledLobby installed) {
        if (!server.isSameThread()) throw new IllegalStateException("Primary lobby requires the server thread");
        if (installedPrimary == null || !installedPrimary.receipt().equals(installed.receipt()))
            throw new IllegalArgumentException("Installation is not owned by this server");
    }

    CompletableFuture<RuntimeMap> createLobbyWorldAsync(MapDefinition map, SpatialContextId id) {
        if (map.kind() != MapKind.LOBBY) throw new IllegalArgumentException("Lobby map required");
        String runtimeId = "lobby_" + id.value().toString().replace("-", "");
        if (lobbyCreations.containsKey(id) || leases.contains(runtimeId)) throw new IllegalStateException("Lobby runtime already exists");
        var creation = creator.open(runtimeId, WorldPurpose.LOBBY, id.value(), map,
            WorldSource.runtimeTemplate(map.worldTemplateId(), map.artifactRevision()), () -> {});
        lobbyCreations.put(id, creation);
        creation.settled().thenRunAsync(() -> lobbyCreations.remove(id, creation), server);
        return creator.deliver(creation);
    }

    void cancelLobbyWorldCreation(SpatialContextId id) {
        var creation = lobbyCreations.get(id);
        if (creation != null) creation.cancel();
    }

    CompletableFuture<PreparedSpatialRuntime> prepareLobbyWorld(RuntimeMap runtime,
            LobbyRelease release, VoiceContributionSink sink) {
        var lease = leases.require(runtime, WorldPurpose.LOBBY);
        if (lease.ownership() == WorldLifecycleOwnership.SERVER_PRIMARY)
            throw new IllegalArgumentException("Primary lobby requires installed preparation");
        return preparations.prepareSpatialWorld(runtime, release, new SpatialContextId(lease.owner()), sink);
    }

    RuntimeCreation openPreviewWorld(MapDefinition map, UUID viewer, PublishedMatchSource selected) {
        String safeMapId = map.id().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        String id = "preview_" + viewer.toString().replace("-", "") + "_" + safeMapId
            + "_" + UUID.randomUUID().toString().replace("-", "");
        boolean lobby = map.kind() == MapKind.LOBBY;
        if (selected == null) {
            var source = lobby ? WorldSource.runtimeTemplate(map.worldTemplateId(), map.artifactRevision())
                : new WorldSource.Template(map.worldTemplateId(), map.artifactRevision());
            return creator.open(id, WorldPurpose.PREVIEW, viewer, map, source, () -> {});
        }
        return creator.open(id, WorldPurpose.PREVIEW, viewer, map, selected, publicationStaging, lobby, true, () -> {});
    }

    CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime) {
        return preparations.preparePreviewWorld(runtime);
    }

    CompletableFuture<PreparedSpatialRuntime> prepareCompiledPreview(RuntimeMap runtime,
            LobbyRelease release, SpatialContextId context, VoiceContributionSink sink) {
        leases.require(runtime, WorldPurpose.PREVIEW);
        return preparations.prepareSpatialWorld(runtime, release, context, sink);
    }
}
