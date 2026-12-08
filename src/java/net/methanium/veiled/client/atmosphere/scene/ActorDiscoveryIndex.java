package net.methanium.veiled.client.atmosphere.scene;

import net.methanium.veiled.client.session.ClientAudienceState;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

final class ActorDiscoveryIndex {
    private ActorDiscoveryIndex() {}

    static ActorCoveragePlan<Entity> scan(Minecraft client, Iterable<Entity> entities, Vec3 camera,
            double radius, int capacity, SceneCaptureBudget budget) {
        long start = budget.startPhase();
        var plan = ActorCandidatePlanner.plan(entities, entity -> {
            if (!visibleToViewer(client, entity)) return null;

            // Collision bounds only order extraction. A submitted feature can extend beyond them.
            boolean near = entity.getBoundingBox().intersects(camera.x - radius, camera.y - radius, camera.z - radius,
                camera.x + radius, camera.y + radius, camera.z + radius);
            return new ActorCandidatePlanner.Candidate<>(entity, entity.getId(), near,
                entity.position().distanceToSqr(camera));
        }, capacity, budget::hasCpuTime);
        budget.endPhase(SceneCaptureBudget.Phase.ACTOR_DISCOVERY, start);
        return plan;
    }

    static boolean visibleToViewer(Minecraft client, Entity entity) {
        if (entity.isRemoved() || client.player == null) return false;
        if (entity instanceof Player player && ClientAudienceState.isObserving(player.getUUID())) {
            return ClientAudienceState.inObservedMatch() && ClientAudienceState.isOrdinaryObserver(player.getUUID());
        }
        return !entity.isSpectator() && !entity.isInvisibleTo(client.player);
    }
}
