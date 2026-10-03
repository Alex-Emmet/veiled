package net.methanium.veiled.world;

import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.acoustic.AcousticRuntime;
import net.methanium.veiled.position.RuntimePositionPlan;

public record PreparedMatchRuntime(RuntimeMap world, AcousticRuntime acoustics, RuntimePositionPlan positions) {
    public PreparedMatchRuntime {
        java.util.Objects.requireNonNull(world);
        java.util.Objects.requireNonNull(acoustics);
        java.util.Objects.requireNonNull(positions);
    }
}
