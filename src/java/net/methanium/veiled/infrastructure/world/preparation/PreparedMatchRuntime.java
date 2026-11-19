package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.position.RuntimePositionPlan;

public record PreparedMatchRuntime(RuntimeMap world, AcousticRuntime acoustics, RuntimePositionPlan positions,
        net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData navigation, java.util.concurrent.CompletableFuture<Void> phaseChunksReady) {
    public PreparedMatchRuntime(RuntimeMap world, AcousticRuntime acoustics, RuntimePositionPlan positions,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData navigation) {
        this(world, acoustics, positions, navigation, java.util.concurrent.CompletableFuture.completedFuture(null));
    }
    public PreparedMatchRuntime(RuntimeMap world, AcousticRuntime acoustics, RuntimePositionPlan positions) {
        this(world, acoustics, positions, null);
    }
    public PreparedMatchRuntime {
        java.util.Objects.requireNonNull(world);
        java.util.Objects.requireNonNull(acoustics);
        java.util.Objects.requireNonNull(positions);
    }
}
