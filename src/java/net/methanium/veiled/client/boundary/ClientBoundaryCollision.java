package net.methanium.veiled.client.boundary;

import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.position.EntityBoundaryCollision;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

// Local prediction of known-boundary contact. The server repeats the same resolution and stays authoritative.
public final class ClientBoundaryCollision {
    private ClientBoundaryCollision() {}

    public static Vec3 constrain(LocalPlayer player, Vec3 requested, Vec3 candidate) {
        if (player.isSpectator() || player.noPhysics) return candidate;
        var context = ClientSpatialState.context();
        String dimension = player.level().dimension().identifier().toString();
        if (ClientBoundaryTransfer.pending() && context != null && context.dimension().equals(dimension))
            return new Vec3(0, candidate.y, 0);
        var plan = ClientBoundaryState.collisionPlan(context, dimension);
        return plan == null || plan.volumes().isEmpty() ? candidate : EntityBoundaryCollision.constrain(player, plan, requested, candidate);
    }
}
