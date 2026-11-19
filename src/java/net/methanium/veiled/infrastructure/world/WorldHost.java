package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.infrastructure.world.runtime.DynamicWorldDiagnostics;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.session.state.MatchId;

public interface WorldHost extends net.methanium.veiled.infrastructure.world.api.LobbyWorlds, net.methanium.veiled.infrastructure.world.api.EditorInspectionWorlds, net.methanium.veiled.infrastructure.world.api.PublicationWorlds {
    default WorldLocation waitingAnchor() { return lobby(); }
    default <T> CompletableFuture<T> submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage stage,
            java.util.concurrent.Callable<T> operation) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Artifact worker is unavailable"));
    }
    default void tick() {}
    default void shutdown() {}
    // Consumes source on entry, including when creation is rejected.
    default CompletableFuture<RuntimeMap> createMatchWorldAsync(ResolvedMatchSource source, MatchId matchId) {
        source.close();
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Release-bound world creation is unavailable"));
    }
    default PreparationTimeouts preparationTimeouts() { return VeiledWorldConfig.DEFAULT_TIMEOUTS; }
    default PreparationLimits preparationLimits() { return PreparationLimits.DEFAULT; }
    default boolean hasCompiledAcoustics(MapDefinition map) { return false; }
    default boolean hasRuntimeTemplate(MapDefinition map) { return false; }
    default void publishCompiledAcoustics(MapDefinition definition, net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology) { throw new UnsupportedOperationException("Acoustic publication is unavailable"); }
    default void invalidatePublishedAcoustics(String templateId, long revision) {}
    default void invalidateEditorAcoustics(String runtimeId) {}
    default void invalidateEditorGeometry() {}
    default java.util.Optional<MatchPreparationProgress> editorAcousticProgress(net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey key) {
        return java.util.Optional.empty();
    }
    default CompletableFuture<net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology> compileEditorAcoustics(
            RuntimeMap runtime, MapDefinition definition, net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey key) {
        return inspectEditorAcoustics(runtime, definition, key);
    }
    default void cancelPreparation(RuntimeMap runtime) { releasePreparation(runtime); }
    default void cancelMatchWorldCreation(MatchId matchId) { throw new UnsupportedOperationException("Match creation cancellation is unavailable"); }
    default CompletableFuture<net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology> inspectEditorAcoustics(
            RuntimeMap runtime, MapDefinition definition, net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey key) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Acoustic inspection is unavailable"));
    }
    default WorldHostDiagnostics diagnostics() {
        return new WorldHostDiagnostics(0, 0, 0, 0, 0,
            new DynamicWorldDiagnostics(0, 0, 0, 0, 0, java.util.List.of()));
    }
    WorldLocation lobby();
    default WorldLocation recoveryLocation() { return waitingAnchor(); }
    default void leaveScene(net.minecraft.server.level.ServerPlayer player) {}
    default void enterLobby(net.minecraft.server.level.ServerPlayer player) {
        net.methanium.veiled.server.connection.PlayerSafetyPolicy.enforce(player);
        net.methanium.veiled.server.runtime.InventoryPolicy.clear(player);
        player.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
        var destination = recoveryLocation();
        net.methanium.veiled.server.connection.MinecraftPlayerAdapter.teleport(player, destination.level(), destination.position());
    }
    default SpatialArtifactPins artifactPins() { throw new UnsupportedOperationException("Release retention is unavailable"); }
    default CompletableFuture<RuntimeMap> createLobbyWorldAsync(MapDefinition map, net.methanium.veiled.spatial.SpatialContextId id) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Lobby worlds are unavailable"));
    }
    default void cancelLobbyWorldCreation(net.methanium.veiled.spatial.SpatialContextId id) { throw new UnsupportedOperationException("Lobby creation cancellation is unavailable"); }
    default CompletableFuture<PreparedSpatialRuntime> prepareLobbyWorld(RuntimeMap runtime,
            net.methanium.veiled.server.lobby.LobbyRelease release, net.methanium.veiled.server.spatial.VoiceContributionSink sink) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Lobby preparation is unavailable"));
    }
    default CompletableFuture<PreparedSpatialRuntime> prepareCompiledPreview(RuntimeMap runtime,
            net.methanium.veiled.server.lobby.LobbyRelease release, net.methanium.veiled.spatial.SpatialContextId context,
            net.methanium.veiled.server.spatial.VoiceContributionSink sink) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Compiled preview is unavailable"));
    }
    WorldState templateState(MapDefinition map);
    default WorldState templateState(MapDefinition map, WorldPurpose purpose) { return templateState(map); }
    RuntimeMap createMatchWorld(MapDefinition map, MatchId matchId);
    RuntimeMap createEditorWorld(MapDefinition map, UUID editor);
    RuntimeMap createPreviewWorld(MapDefinition map, UUID viewer);
    RuntimeMap createNewEditorWorld(String templateId, UUID editor, double initialRadius);
    RuntimeMap createNewEditorWorldFrom(String templateId, UUID editor, double initialRadius, WorldSource source);
    RuntimeMap createForkEditorWorld(MapDefinition source, String newId, UUID editor);
    RuntimeMap createMigrationWorld(MapDefinition legacyMap, UUID administrator);
    default CompletableFuture<RuntimeMap> createMatchWorldAsync(MapDefinition map, MatchId matchId) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Asynchronous world creation is unavailable"));
    }
    default CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Asynchronous world creation is unavailable"));
    }
    default CompletableFuture<RuntimeMap> createPreviewWorldAsync(MapDefinition map, UUID viewer) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Asynchronous world creation is unavailable"));
    }
    default CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double radius, WorldSource source) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Asynchronous world creation is unavailable"));
    }
    default CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double radius) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Asynchronous world creation is unavailable"));
    }
    default CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition source, String newId, UUID editor) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Asynchronous world creation is unavailable"));
    }
    default CompletableFuture<RuntimeMap> createMigrationWorldAsync(MapDefinition map, UUID administrator) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Asynchronous world creation is unavailable"));
    }
    CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime);
    PositionRegion finishNewEditorWorld(RuntimeMap runtime);
    CompletableFuture<PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime);
    default CompletableFuture<PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime,
            java.util.function.Consumer<MatchPreparationProgress> progress) {
        return prepareMatchWorld(runtime);
    }
    CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime);
    void publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition);
    default CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Asynchronous publication is unavailable"));
    }
    default CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition,
            net.methanium.veiled.map.publication.PublicationProgress progress) {
        return publishEditorWorldAsync(editorWorld, definition);
    }
    default CompletableFuture<Void> publishMatchTemplateAsync(MapDefinition definition,
            net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology) { return CompletableFuture.failedFuture(new UnsupportedOperationException("Match template publication is unavailable")); }
    void discardPublishedRevision(MapDefinition definition);
    void release(RuntimeMap runtimeMap);
    default void releasePreparation(RuntimeMap runtime) { throw new UnsupportedOperationException("Preparation release is unavailable"); }
    default void activatePreparedRuntime(RuntimeMap runtime) { releasePreparation(runtime); }
    void pruneTemplateHistory(java.util.Collection<MapDefinition> liveDefinitions, int retainedUnreferencedRevisions);
}
