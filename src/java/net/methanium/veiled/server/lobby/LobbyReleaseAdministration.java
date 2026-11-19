package net.methanium.veiled.server.lobby;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;
import net.methanium.veiled.infrastructure.world.api.LobbyWorlds;
import net.minecraft.server.level.ServerPlayer;

public final class LobbyReleaseAdministration {
    private final Runnable requireWaiting;
    private final Consumer<ServerPlayer> requireNoMapPreview;
    private final Consumer<String> requireUnusedMapId;
    private final MapEditorWorldController editorWorlds;
    private final MapRepository maps;
    private final MapAdministrationService mapAdmin;
    private final MapStorageCoordinator mapStorage;
    private final MapSaveTransactionStore transactions;
    private final LobbyReleaseStore releases;
    private final LobbyWorlds worldHost;
    private final Path worldConfigPath;
    private final Executor server;

    public LobbyReleaseAdministration(Runnable requireWaiting, Consumer<ServerPlayer> requireNoMapPreview,
            Consumer<String> requireUnusedMapId, MapEditorWorldController editorWorlds, MapRepository maps,
            MapAdministrationService mapAdmin, MapStorageCoordinator mapStorage, MapSaveTransactionStore transactions,
            LobbyReleaseStore releases, LobbyWorlds worldHost, Path worldConfigPath, Executor server) {
        this.requireWaiting = requireWaiting;
        this.requireNoMapPreview = requireNoMapPreview;
        this.requireUnusedMapId = requireUnusedMapId;
        this.editorWorlds = editorWorlds;
        this.maps = maps;
        this.mapAdmin = mapAdmin;
        this.mapStorage = mapStorage;
        this.transactions = transactions;
        this.releases = releases;
        this.worldHost = worldHost;
        this.worldConfigPath = worldConfigPath;
        this.server = server;
    }

    public void createLobbyEditor(ServerPlayer editor, String mapId, double radius) {
        requireWaiting.run();
        requireNoMapPreview.accept(editor);
        requireUnusedMapId.accept(mapId);
        editorWorlds.createLobby(editor, mapId, radius);
    }

    public CompletableFuture<LobbyRelease> sealLobbyRelease(String mapId, long revision, String releaseId) {
        requireWaiting.run();
        if (mapStorage.busy()) throw new IllegalStateException("Map storage is busy");
        var definition = maps.require(mapId);
        if (definition.revision() != revision || definition.kind() != MapKind.LOBBY
                || mapAdmin.hasActiveSessionFor(mapId) || transactions.hasTransactionForMap(mapId))
            throw new IllegalStateException("Seal requires the exact committed lobby publication and a closed workspace");
        var pin = worldHost.artifactPins().pin(definition.worldTemplateId(), definition.artifactRevision());
        return worldHost.submitArtifact(PerformanceStage.ACOUSTIC_ARTIFACT_WRITE,
            () -> releases.seal(releaseId, definition)).whenCompleteAsync((release, failure) -> {
                try { pin.close(); } catch (Exception error) { throw new IllegalStateException("Cannot release temporary lobby pin", error); }
            }, server);
    }

    public CompletableFuture<Void> selectLobbyRelease(String releaseId) {
        return worldHost.submitArtifact(PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> {
            var release = releases.read(releaseId);
            releases.verify(release);
            PublicLobbyConfig.select(worldConfigPath, releaseId);
            return null;
        });
    }
}
