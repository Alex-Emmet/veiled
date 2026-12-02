package net.methanium.veiled.infrastructure.world.api;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import net.methanium.veiled.map.runtime.RuntimeMap;

public interface RuntimeCreation {
    String runtimeId();
    CompletableFuture<RuntimeMap> result();
    RuntimeMap take();
    void cancel();
    CompletableFuture<Void> workersFinished();
    CompletableFuture<Void> quiesced();
    CompletableFuture<Void> settled();
    default Future.State settlementState() { return settled().state(); }
}
