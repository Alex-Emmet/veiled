package net.methanium.veiled.infrastructure.world.api;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.world.WorldHostDiagnostics;

public interface WorldDiagnostics {
    <T> CompletableFuture<T> submitArtifact(PerformanceStage stage, Callable<T> operation);
    WorldHostDiagnostics diagnostics();
}
