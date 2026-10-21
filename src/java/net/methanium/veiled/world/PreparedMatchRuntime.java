package net.methanium.veiled.world;

import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.acoustic.AcousticRuntime;
import net.methanium.veiled.position.RuntimePositionPlan;

public record PreparedMatchRuntime(RuntimeMap world, AcousticRuntime acoustics, RuntimePositionPlan positions,
        net.methanium.veiled.navigation.NavigationTransferData navigation, java.util.concurrent.CompletableFuture<Void> phaseChunksReady) {
    public PreparedMatchRuntime(RuntimeMap world, AcousticRuntime acoustics, RuntimePositionPlan positions,
            net.methanium.veiled.navigation.NavigationTransferData navigation) {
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
