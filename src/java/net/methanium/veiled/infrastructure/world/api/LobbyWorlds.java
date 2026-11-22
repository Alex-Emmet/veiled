package net.methanium.veiled.infrastructure.world.api;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.infrastructure.world.preparation.OwnedSpatialPreparation;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.spatial.SpatialContextId;

public interface LobbyWorlds {
    WorldLocation recoveryLocation();
    <T> CompletableFuture<T> submitArtifact(PerformanceStage stage, Callable<T> operation);
    <T> WorldIoExecutor.Submission<T> submitArtifactJob(PerformanceStage stage, Callable<T> operation);
    SpatialArtifactPins artifactPins();
    default RuntimeMap bindPrimaryLobby(InstalledLobby installed, SpatialContextId id) {
        throw new UnsupportedOperationException("Primary lobby binding is unavailable");
    }
    default OwnedSpatialPreparation prepareInstalledLobby(RuntimeMap runtime, InstalledLobby installed, VoiceContributionSink sink,
            LongSupplier clock) {
        throw new UnsupportedOperationException("Primary lobby preparation is unavailable");
    }
    default DetachedStorageDrain detachPrimaryLobbyForShutdown(RuntimeMap runtime, AutoCloseable pin) {
        throw new UnsupportedOperationException("Primary lobby detachment is unavailable");
    }
    CompletableFuture<RuntimeMap> createLobbyWorldAsync(MapDefinition map, SpatialContextId id);
    void cancelLobbyWorldCreation(SpatialContextId id);
    CompletableFuture<PreparedSpatialRuntime> prepareLobbyWorld(RuntimeMap runtime, LobbyRelease release, VoiceContributionSink sink);
    PreparationTimeouts preparationTimeouts();
    PreparationLimits preparationLimits();
    void cancelPreparation(RuntimeMap runtime);
    void releasePreparation(RuntimeMap runtime);
    void release(RuntimeMap runtime);
}
