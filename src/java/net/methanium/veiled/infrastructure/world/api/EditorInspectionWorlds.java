package net.methanium.veiled.infrastructure.world.api;

import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;

public interface EditorInspectionWorlds {
    <T> CompletableFuture<T> submitArtifact(PerformanceStage stage, Callable<T> operation);
    CompletableFuture<AcousticTopology> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition, AcousticCompilationKey key);
    Optional<MatchPreparationProgress> editorAcousticProgress(AcousticCompilationKey key);
    PreparationTimeouts preparationTimeouts();
    boolean hasCompiledAcoustics(MapDefinition definition);
    void invalidateEditorAcoustics(String runtimeId);
    void cancelPreparation(RuntimeMap runtime);
}
