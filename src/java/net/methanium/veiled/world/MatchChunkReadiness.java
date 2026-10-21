package net.methanium.veiled.world;

import java.util.concurrent.CompletableFuture;

public record MatchChunkReadiness(CompletableFuture<Void> initialReady, CompletableFuture<Void> phaseReady,
        CompletableFuture<Void> allReady) {}
