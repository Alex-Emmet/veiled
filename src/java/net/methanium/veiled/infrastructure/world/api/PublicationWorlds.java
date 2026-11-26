package net.methanium.veiled.infrastructure.world.api;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.PublicationProgress;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.runtime.RuntimeMap;

public interface PublicationWorlds {
    <T> CompletableFuture<T> submitArtifact(PerformanceStage stage, Callable<T> operation);
    boolean hasRuntimeTemplate(MapDefinition definition);
    CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap runtime, MapDefinition definition, PublicationProgress progress);
    CompletableFuture<Void> publishMatchTemplateAsync(MapDefinition definition, AcousticTopology topology);
    CompletableFuture<Void> installPublishedWorldAsync(RuntimeMap editor, MapDefinition definition, AcousticTopology topology,
        PublicationRepository repository, PublicationRepository.Intent intent, PublicationProgress progress);
    void publishCompiledAcoustics(MapDefinition definition, AcousticTopology topology);
}
