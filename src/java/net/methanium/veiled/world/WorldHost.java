package net.methanium.veiled.world;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.game.MatchId;

public interface WorldHost {
    default WorldLocation waitingAnchor() { return lobby(); }
    default <T> CompletableFuture<T> submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage stage,
            java.util.concurrent.Callable<T> operation) {
        try { return CompletableFuture.completedFuture(operation.call()); }
        catch (Exception failure) { return CompletableFuture.failedFuture(failure); }
    }
    default void tick() {}
    default void shutdown() {}
    default PreparationTimeouts preparationTimeouts() { return VeiledWorldConfig.DEFAULT_TIMEOUTS; }
    default PreparationLimits preparationLimits() { return PreparationLimits.DEFAULT; }
    default boolean hasCompiledAcoustics(MapDefinition map) { return false; }
    default void publishCompiledAcoustics(MapDefinition definition, net.methanium.veiled.acoustic.AcousticTopology topology) {}
    default void invalidatePublishedAcoustics(String templateId, long revision) {}
    default void invalidateEditorAcoustics(String runtimeId) {}
    default void invalidateEditorGeometry() {}
    default java.util.Optional<MatchPreparationProgress> editorAcousticProgress(net.methanium.veiled.acoustic.AcousticCompilationKey key) {
        return java.util.Optional.empty();
    }
    default CompletableFuture<net.methanium.veiled.acoustic.AcousticTopology> compileEditorAcoustics(
            RuntimeMap runtime, MapDefinition definition, net.methanium.veiled.acoustic.AcousticCompilationKey key) {
        return inspectEditorAcoustics(runtime, definition, key);
    }
    default void cancelPreparation(RuntimeMap runtime) { releasePreparation(runtime); }
    default void cancelMatchWorldCreation(MatchId matchId) {}
    default CompletableFuture<net.methanium.veiled.acoustic.AcousticTopology> inspectEditorAcoustics(
            RuntimeMap runtime, MapDefinition definition, net.methanium.veiled.acoustic.AcousticCompilationKey key) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Acoustic inspection is unavailable"));
    }
    default WorldHostDiagnostics diagnostics() {
        return new WorldHostDiagnostics(0, 0, 0, 0, 0,
            new DynamicWorldDiagnostics(0, 0, 0, 0, 0, java.util.List.of()));
    }
    WorldLocation lobby();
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
        return CompletableFuture.completedFuture(createMatchWorld(map, matchId));
    }
    default CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor) {
        return CompletableFuture.completedFuture(createEditorWorld(map, editor));
    }
    default CompletableFuture<RuntimeMap> createPreviewWorldAsync(MapDefinition map, UUID viewer) {
        return CompletableFuture.completedFuture(createPreviewWorld(map, viewer));
    }
    default CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double radius, WorldSource source) {
        return CompletableFuture.completedFuture(createNewEditorWorldFrom(templateId, editor, radius, source));
    }
    default CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double radius) {
        return CompletableFuture.completedFuture(createNewEditorWorld(templateId, editor, radius));
    }
    default CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition source, String newId, UUID editor) {
        return CompletableFuture.completedFuture(createForkEditorWorld(source, newId, editor));
    }
    default CompletableFuture<RuntimeMap> createMigrationWorldAsync(MapDefinition map, UUID administrator) {
        return CompletableFuture.completedFuture(createMigrationWorld(map, administrator));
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
        publishEditorWorld(editorWorld, definition);
        return CompletableFuture.completedFuture(null);
    }
    default CompletableFuture<Void> publishMatchTemplateAsync(MapDefinition definition,
            net.methanium.veiled.acoustic.AcousticTopology topology) { return CompletableFuture.completedFuture(null); }
    void discardPublishedRevision(MapDefinition definition);
    void release(RuntimeMap runtimeMap);
    default void releasePreparation(RuntimeMap runtime) {}
    default void activatePreparedRuntime(RuntimeMap runtime) { releasePreparation(runtime); }
    void pruneTemplateHistory(java.util.Collection<MapDefinition> liveDefinitions, int retainedUnreferencedRevisions);
}
