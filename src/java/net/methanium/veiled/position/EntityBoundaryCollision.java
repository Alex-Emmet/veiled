package net.methanium.veiled.position;

import net.methanium.veiled.position.boundary.BoundaryBox;
import net.methanium.veiled.position.boundary.BoundaryVector;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

// Minecraft movement adapter shared by server authority and client prediction, so both resolve contact identically.
public final class EntityBoundaryCollision {
    private static final int MAX_COMBINED_CANDIDATES = 3;

    private EntityBoundaryCollision() {}

    // Combines vanilla's block-collided candidate, including step attempts, with the plan before any movement side effect.
    public static Vec3 constrain(Entity entity, CompiledMovementPlan plan, Vec3 requested, Vec3 candidate) {
        AABB box = entity.getBoundingBox();
        BoundaryBox start = new BoundaryBox(box.minX, box.minZ, box.maxX, box.maxZ);
        // Invalid starting poses belong to recovery, not to contact resolution.
        if (!plan.contains(start)) return candidate;
        var level = entity.level();
        for (int attempt = 0; attempt < MAX_COMBINED_CANDIDATES; attempt++) {
            var wanted = horizontal(candidate);
            var move = plan.slide(start, wanted);
            if (close(plan, move.delta(), wanted) && !move.budgetExhausted()) return candidate;
            // Recheck the boundary's verified legs against blocks. The requested vertical motion keeps a wall from
            // erasing a fall or creating an artificial step.
            var revised = new Vec3(move.delta().x(), requested.y, move.delta().z());
            candidate = Entity.collideBoundingBox(entity, revised, box, level,
                level.getEntityCollisions(entity, box.expandTowards(revised)));
            if (close(plan, horizontal(candidate), move.delta())) return candidate;
        }
        // Stop at the last verified pose rather than accept an unverified displacement.
        var vertical = new Vec3(0, requested.y, 0);
        return Entity.collideBoundingBox(entity, vertical, box, level, level.getEntityCollisions(entity, box.expandTowards(vertical)));
    }

    private static boolean close(CompiledMovementPlan plan, BoundaryVector actual, BoundaryVector expected) {
        double skin = plan.contract().contactSkin();
        return actual.sub(expected).squared() <= skin * skin;
    }

    private static BoundaryVector horizontal(Vec3 motion) {
        return new BoundaryVector(motion.x, motion.z);
    }
}
