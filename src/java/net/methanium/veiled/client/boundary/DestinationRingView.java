package net.methanium.veiled.client.boundary;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The parts of the destination ring the player has a clear line to. {@code strength} is the ring's own fade at the clearest one. */
public record DestinationRingView(double strength, List<Vec3> points) {
    public static final DestinationRingView NONE = new DestinationRingView(0, List.of());

    private static final int SAMPLES_PER_SIDE = 4;
    private static final double SAMPLE_SPACING = 1.5;

    /** Samples the ring extracted for this view, starting from the side nearest to the player. */
    public static DestinationRingView of(LevelRenderState state, LocalPlayer player) {
        var frame = BoundaryRenderer.destination(state);
        var target = ClientSpatialState.target();
        if (frame == null || frame.distant() || frame.presentation().opacity() == 0 || target == null) return NONE;

        var ring = target.destination();
        var anchor = ring.anchor();
        double base = frame.fadeFromFeet() ? player.getY() : anchor.y();
        double tallest = frame.fadeFromFeet() ? 1.2 : Math.min(1.2, ring.verticalTolerance());
        double nearest = Math.atan2(player.getZ() - anchor.z(), player.getX() - anchor.x());
        double turn = Math.min(Math.PI / SAMPLES_PER_SIDE, SAMPLE_SPACING / ring.horizontalRadius());

        var points = new ArrayList<Vec3>();
        var eye = state.cameraRenderState.pos;
        var body = player.getBoundingBox();
        double strength = 0;
        var heights = new double[] {tallest * .25, tallest * .9};
        for (int side = -SAMPLES_PER_SIDE; side <= SAMPLES_PER_SIDE; side++) {
            double angle = nearest + side * turn;
            for (double height : heights) {
                var point = new Vec3(anchor.x() + Math.cos(angle) * ring.horizontalRadius(), base + height,
                    anchor.z() + Math.sin(angle) * ring.horizontalRadius());
                double shown = strength(point, body, frame.fadeFromFeet());
                if (shown <= .05 || !visible(point, eye, player)) continue;
                points.add(point);
                strength = Math.max(strength, shown);
            }
        }
        return new DestinationRingView(strength, List.copyOf(points));
    }

    // Matches the fade in movement_boundary.fsh.
    private static double strength(Vec3 point, AABB body, boolean fadeFromFeet) {
        double x = Math.max(0, Math.max(body.minX - point.x, point.x - body.maxX));
        double y = Math.max(0, Math.max(body.minY - point.y, point.y - body.maxY));
        double z = Math.max(0, Math.max(body.minZ - point.z, point.z - body.maxZ));
        double distance = Math.sqrt(x * x + y * y + z * z);
        double shown = (1 - GuidanceAppearance.smoothstep(BoundaryMaterial.NEAR_DISTANCE, BoundaryMaterial.DESTINATION_FAR_DISTANCE, distance))
            * GuidanceAppearance.smoothstep(0, .5, Math.hypot(x, z));
        return fadeFromFeet ? shown * (1 - GuidanceAppearance.smoothstep(body.minY, body.minY + 2.5, point.y)) : shown;
    }

    private static boolean visible(Vec3 point, Vec3 eye, LocalPlayer player) {
        return player.level().clip(new ClipContext(eye, point, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
            .getType() == HitResult.Type.MISS;
    }
}
