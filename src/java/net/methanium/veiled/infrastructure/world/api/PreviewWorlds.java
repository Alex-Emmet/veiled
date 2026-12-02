package net.methanium.veiled.infrastructure.world.api;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.spatial.SpatialContextId;

public interface PreviewWorlds extends TemplateWorlds, RuntimeReleaseWorlds {
    RuntimeCreation openPreviewWorld(MapDefinition map, UUID viewer, PublishedMatchSource source);
    void cancelPreparation(RuntimeMap runtime);
    SpatialArtifactPins artifactPins();
    <T> CompletableFuture<T> submitArtifact(PerformanceStage stage, Callable<T> operation);
    CompletableFuture<RuntimeMap> createPreviewWorldAsync(MapDefinition map, UUID viewer);
    default CompletableFuture<RuntimeMap> createPreviewWorldAsync(MapDefinition map, UUID viewer,
            net.methanium.veiled.infrastructure.world.PublishedMatchSource source) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Publication preview is unavailable"));
    }
    CompletableFuture<PreparedSpatialRuntime> prepareCompiledPreview(RuntimeMap runtime, LobbyRelease release,
        SpatialContextId context, VoiceContributionSink sink);
    CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime);
    void releasePreparation(RuntimeMap runtime);
}
