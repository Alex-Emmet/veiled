package net.methanium.veiled.infrastructure.world.api;

import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;

public interface EditorInspectionWorlds {
    <T> CompletableFuture<T> submitArtifact(PerformanceStage stage, Callable<T> operation);
    CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition, AcousticCompilationKey key);
    default CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key, PreparationTrace trace) {
        return compileEditorAcoustics(runtime, definition, key);
    }
    default CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key, PreparationTrace trace, NavigationCompileSource source) {
        if (source == null) return compileEditorAcoustics(runtime, definition, key, trace);
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Pinned navigation source is unavailable"));
    }
    default CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key, PreparationTrace trace, NavigationCompileSource source, Supplier<CompletableFuture<Void>> sealEditor) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Sealed editor capture is unavailable"));
    }
    default CompletableFuture<MapCompilationResult> compileEditorNavigation(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key, PreparationTrace trace, NavigationCompileSource source, Supplier<CompletableFuture<Void>> sealEditor,
            java.util.concurrent.Callable<net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology> retainedAcoustics) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Navigation capture is unavailable"));
    }
    Optional<MatchPreparationProgress> editorAcousticProgress(AcousticCompilationKey key);
    PreparationTimeouts preparationTimeouts();
    boolean hasCompiledAcoustics(MapDefinition definition);
    void invalidateEditorAcoustics(String runtimeId);
    void cancelPreparation(RuntimeMap runtime);
}
