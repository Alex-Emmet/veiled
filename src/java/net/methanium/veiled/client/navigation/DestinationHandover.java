package net.methanium.veiled.client.navigation;

import java.util.List;
import java.util.function.Supplier;
import net.methanium.veiled.client.boundary.DestinationRingView;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Fades the guidance line out while the player can see the destination ring, and back in when they lose sight of it. */
final class DestinationHandover {
    private static final double LOOK_INTERVAL = .1;
    // Ring strengths at which the line starts to fade and is gone.
    private static final double STARTS = .2, COMPLETE = .55;
    // A ring in sight across a gap or from another floor is not close until little of the route is left.
    private static final double CLOSE = 8, FAR = 12;
    private static final double RATE = 6;

    private DestinationRingView ring = DestinationRingView.NONE;
    private double progress, sinceLook;

    /** 0 while only the line guides the player, 1 once the ring has replaced it. */
    double progress() { return progress; }

    List<Vec3> ringPoints() { return ring.points(); }

    void reset() {
        ring = DestinationRingView.NONE;
        progress = 0;
        sinceLook = LOOK_INTERVAL;
    }

    void update(double seconds, double remaining, Supplier<DestinationRingView> look) {
        sinceLook += seconds;
        if (sinceLook >= LOOK_INTERVAL) {
            ring = look.get();
            sinceLook = 0;
        }
        double near = Math.clamp((FAR - remaining) / (FAR - CLOSE), 0, 1);
        double wanted = GuidanceAppearance.smoothstep(STARTS, COMPLETE, ring.strength() * near);
        // Never keep fading the line against a ring that is now weaker or occluded.
        progress = wanted - progress < .01 ? wanted : Mth.lerp(1 - Math.exp(-RATE * seconds), progress, wanted);
    }
}
