package net.methanium.veiled.server.spatial;

import net.methanium.veiled.position.boundary.BoundaryBox;
import net.methanium.veiled.position.boundary.BoundaryVector;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.position.boundary.VerticalPolicy;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

// Minecraft movement adapter: every accepted displacement satisfies both block collision and the boundary plan.
public final class ServerBoundaryCollision {
    // Vanilla only snaps to a claim within this squared distance of the server's own move result
    private static final double VANILLA_SNAP_DISTANCE_SQR = 0.0625;

    private ServerBoundaryCollision() {}

    public static BoundaryBox body(AABB box) {
        return new BoundaryBox(box.minX, box.minZ, box.maxX, box.maxZ);
    }

    // Called with vanilla's block-collided candidate, including step attempts, before any movement side effect.
    public static Vec3 constrain(ServerPlayer player, Vec3 requested, Vec3 candidate) {
        var plan = plan(player);
        if (plan != null)
            candidate = net.methanium.veiled.position.EntityBoundaryCollision.constrain(player, plan, requested, candidate);
        var room = room(player);
        if (room == null) return candidate;
        var box = player.getBoundingBox();
        var clipped = room.clip(box, candidate);
        if (clipped.equals(candidate)) return candidate;
        var level = player.level();
        // Vanilla can change the direction of a clipped candidate when resolving blocks.
        var resolved = Entity.collideBoundingBox(player, clipped, box, level, level.getEntityCollisions(player, box.expandTowards(clipped)));
        return room.clip(box, resolved);
    }

    // Packet acceptance gate: the handler must not overwrite the clipped pose with claimed coordinates outside the plan.
    public static boolean acceptsClaim(ServerPlayer player, double x, double y, double z) {
        var movement = new Vec3(x - player.getX(), y - player.getY(), z - player.getZ());
        var box = player.getBoundingBox();
        // A sweep across this rounding gap rejects wall sliding; the body is wider than the gap, so containment suffices
        if (movement.horizontalDistanceSqr() <= VANILLA_SNAP_DISTANCE_SQR) {
            var room = room(player);
            var plan = plan(player);
            var claimed = box.move(movement);
            return (room == null || !room.contains(box) || room.contains(claimed))
                && (plan == null || !plan.contains(body(box)) || plan.contains(body(claimed)));
        }
        return acceptsMovement(player, box, movement);
    }

    static boolean acceptsMovement(ServerPlayer player, AABB box, Vec3 movement) {
        var room = room(player);
        if (room != null && !room.accepts(box, movement)) return false;
        CompiledMovementPlan plan = plan(player);
        if (plan == null) return true;
        BoundaryBox current = body(box);
        return !plan.contains(current) || plan.canTraverse(current, horizontal(movement));
    }

    public static void accepted(ServerPlayer player) {
        var manager = ServerRuntime.find(player.level().getServer());
        if (manager != null) manager.boundaries().acceptedMovement(player);
    }

    // A checkpoint is valid only when the complete installed plan, including recovery bands, accepts the pose.
    public static boolean acceptsPose(CompiledMovementPlan plan, ServerPlayer player) {
        return plan == null || plan.contains(body(player.getBoundingBox()))
            && plan.volumes().stream().allMatch(volume -> !(volume.source().verticalPolicy() instanceof VerticalPolicy.RecoveryBand band)
                || player.getY() >= band.minFeetY() && player.getY() <= band.maxFeetY());
    }

    private static net.methanium.veiled.infrastructure.acoustic.geometry.PublishedRoomCollision room(ServerPlayer player) {
        if (player.isSpectator() || player.noPhysics) return null;
        var manager = ServerRuntime.find(player.level().getServer());
        return manager == null ? null : manager.boundaries().roomCollision(player);
    }

    private static CompiledMovementPlan plan(ServerPlayer player) {
        if (player.isSpectator() || player.noPhysics) return null;
        var manager = ServerRuntime.find(player.level().getServer());
        var plan = manager == null ? null : manager.boundaries().collisionPlan(player);
        return plan == null || plan.volumes().isEmpty() ? null : plan;
    }

    private static BoundaryVector horizontal(Vec3 motion) {
        return new BoundaryVector(motion.x, motion.z);
    }
}
