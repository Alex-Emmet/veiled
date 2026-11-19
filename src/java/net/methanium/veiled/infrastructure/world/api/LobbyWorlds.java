package net.methanium.veiled.infrastructure.world.api;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.spatial.SpatialContextId;

public interface LobbyWorlds {
    WorldLocation recoveryLocation();
    <T> CompletableFuture<T> submitArtifact(PerformanceStage stage, Callable<T> operation);
    SpatialArtifactPins artifactPins();
    CompletableFuture<RuntimeMap> createLobbyWorldAsync(MapDefinition map, SpatialContextId id);
    void cancelLobbyWorldCreation(SpatialContextId id);
    CompletableFuture<PreparedSpatialRuntime> prepareLobbyWorld(RuntimeMap runtime, LobbyRelease release, VoiceContributionSink sink);
    PreparationTimeouts preparationTimeouts();
    void cancelPreparation(RuntimeMap runtime);
    void releasePreparation(RuntimeMap runtime);
    void release(RuntimeMap runtime);
}
