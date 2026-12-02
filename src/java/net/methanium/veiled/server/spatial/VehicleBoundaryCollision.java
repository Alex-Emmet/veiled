package net.methanium.veiled.server.spatial;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

public final class VehicleBoundaryCollision {
    private VehicleBoundaryCollision() {}

    public static boolean accepts(Entity vehicle, Vec3 movement) {
        for (var passenger : vehicle.getIndirectPassengers()) {
            if (!(passenger instanceof ServerPlayer player)) continue;
            var direct = player.getVehicle();
            var mounted = direct.getPassengerRidingPosition(player).subtract(player.getVehicleAttachmentPoint(direct));
            var body = player.getBoundingBox().move(mounted.subtract(player.position()));
            if (!ServerBoundaryCollision.acceptsMovement(player, body, movement)) return false;
        }
        return true;
    }
}
