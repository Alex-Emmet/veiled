package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.position.boundary.CompiledBoundaryVolume;

public record PreparedMatchRuntime(RuntimeMap world, AcousticRuntime acoustics, RuntimePositionPlan positions,
        net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData navigation, java.util.concurrent.CompletableFuture<Void> phaseChunksReady, CompiledBoundaryVolume mapBoundary,
        MatchPortalGeometryValidator.Plan portalPlan) {
    public PreparedMatchRuntime(RuntimeMap world, AcousticRuntime acoustics, RuntimePositionPlan positions,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData navigation,
            java.util.concurrent.CompletableFuture<Void> phaseChunksReady, CompiledBoundaryVolume mapBoundary) {
        this(world, acoustics, positions, navigation, phaseChunksReady, mapBoundary, null);
    }
    public PreparedMatchRuntime(RuntimeMap world, AcousticRuntime acoustics, RuntimePositionPlan positions,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData navigation,
            java.util.concurrent.CompletableFuture<Void> phaseChunksReady) {
        this(world, acoustics, positions, navigation, phaseChunksReady, null);
    }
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
