package net.methanium.veiled.client.atmosphere.scene;

import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

final class ActorCandidatePlanner {
    record Candidate(Entity entity, boolean near, double distanceSquared) {}
    record Plan(List<Candidate> candidates, boolean complete, int examined) {}

    private static final Comparator<Candidate> PRIORITY = Comparator.comparing(Candidate::near).reversed()
        .thenComparingDouble(Candidate::distanceSquared).thenComparingInt(candidate -> candidate.entity().getId());

    private ActorCandidatePlanner() {}

    static Plan plan(Iterable<Entity> entities, Predicate<Entity> visible, Vec3 camera, double radius,
            int capacity, SceneCaptureBudget budget) {
        var candidates = new PriorityQueue<Candidate>(capacity, PRIORITY.reversed());
        boolean complete = true;
        int examined = 0;
        for (var entity : entities) {
            if (!budget.hasCpuTime()) {
                complete = false;
                break;
            }
            examined++;
            if (entity.isRemoved() || !visible.test(entity)) continue;

            // A collision box can order extraction, while rendered features can extend beyond it.
            var bounds = entity.getBoundingBox();
            boolean near = bounds.intersects(camera.x - radius, camera.y - radius, camera.z - radius,
                camera.x + radius, camera.y + radius, camera.z + radius);
            var candidate = new Candidate(entity, near, entity.position().distanceToSqr(camera));
            if (candidates.size() == capacity) {
                complete = false;
                if (PRIORITY.compare(candidate, candidates.element()) >= 0) continue;
                candidates.remove();
            }
            candidates.add(candidate);
        }
        return new Plan(candidates.stream().sorted(PRIORITY).toList(), complete, examined);
    }
}
