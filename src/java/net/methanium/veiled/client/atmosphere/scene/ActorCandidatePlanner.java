package net.methanium.veiled.client.atmosphere.scene;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

final class ActorCandidatePlanner {
    record Candidate(Entity entity, boolean near, double distanceSquared, long attempt, long publication) {}
    record Plan(List<Candidate> candidates, int detailed, boolean complete, int examined) {}

    private static final Comparator<Candidate> AGE = Comparator.comparingLong(Candidate::attempt)
        .thenComparingLong(Candidate::publication);
    private static final Comparator<Candidate> NEAR = Comparator.comparing(Candidate::near).reversed();
    private static final Comparator<Candidate> SLOT = Comparator.comparingInt(candidate -> candidate.entity().getId());
    private static final Comparator<Candidate> ADMISSION = NEAR.thenComparing(AGE)
        .thenComparingDouble(Candidate::distanceSquared).thenComparing(SLOT);
    private static final Comparator<Candidate> CAPTURE = AGE.thenComparing(NEAR).thenComparing(SLOT);

    private ActorCandidatePlanner() {}

    static Plan plan(RoundRobinMembers<Entity> entities, Predicate<Entity> visible, Vec3 camera, double radius,
            int capacity, SceneCaptureBudget budget, ToLongFunction<Entity> lastAttempt, ToLongFunction<Entity> lastPublication) {
        if (entities == null) return new Plan(List.of(), 0, false, 0);

        var candidates = new PriorityQueue<Candidate>(capacity, ADMISSION.reversed());
        var evicted = new ArrayList<Candidate>();
        boolean complete = true;
        int examined = 0;
        int members = entities.size();
        while (examined < members) {
            if (!budget.hasActorDiscoveryTime()) {
                complete = false;
                break;
            }
            var entity = entities.next();
            examined++;
            if (entity.isRemoved() || !visible.test(entity)) continue;

            // A collision box can order extraction, while rendered features can extend beyond it.
            var bounds = entity.getBoundingBox();
            boolean near = bounds.intersects(camera.x - radius, camera.y - radius, camera.z - radius,
                camera.x + radius, camera.y + radius, camera.z + radius);
            var candidate = new Candidate(entity, near, entity.position().distanceToSqr(camera),
                lastAttempt.applyAsLong(entity), lastPublication.applyAsLong(entity));
            if (candidates.size() == capacity) {
                if (ADMISSION.compare(candidate, candidates.element()) >= 0) {
                    evicted.add(candidate);
                    continue;
                }
                evicted.add(candidates.remove());
            }
            candidates.add(candidate);
        }
        var ordered = new ArrayList<>(candidates.stream().sorted(CAPTURE).toList());
        ordered.addAll(evicted);
        return new Plan(ordered, candidates.size(), complete, examined);
    }
}
