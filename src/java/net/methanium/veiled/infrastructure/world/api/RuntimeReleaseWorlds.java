package net.methanium.veiled.infrastructure.world.api;

import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.runtime.RuntimeMap;

public interface RuntimeReleaseWorlds {
    void release(RuntimeMap runtime);

    default CompletableFuture<Void> retire(RuntimeMap runtime) {
        release(runtime);
        return CompletableFuture.completedFuture(null);
    }

    default void tickRetirementDuringShutdown() {}

    default boolean advanceRelease(RuntimeMap runtime) {
        release(runtime);
        return true;
    }

    default boolean advanceShutdownRelease(RuntimeMap runtime) {
        return advanceRelease(runtime);
    }
}
