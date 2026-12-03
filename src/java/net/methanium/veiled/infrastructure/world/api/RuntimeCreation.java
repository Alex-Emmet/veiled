package net.methanium.veiled.infrastructure.world.api;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseStatus;
import net.methanium.veiled.map.runtime.RuntimeMap;

public interface RuntimeCreation {
    String runtimeId();
    CompletableFuture<RuntimeMap> result();
    RuntimeMap take();
    void cancel();
    CompletableFuture<Void> workersFinished();
    CompletableFuture<Void> quiesced();
    CompletableFuture<Void> settled();
    default java.util.Optional<ReleaseStatus> releaseStatus() { return java.util.Optional.empty(); }
    default Future.State settlementState() { return settled().state(); }
}
