package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.client.atmosphere.scene.ActorChangeJournal.Bounds;
import net.methanium.veiled.client.atmosphere.scene.ActorCoveragePlan.Envelope;
import net.minecraft.client.renderer.entity.state.EntityRenderState.LeashState;
import net.minecraft.client.renderer.feature.LeashFeatureRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

final class ActorCoveragePlanTest {
    private static final Bounds QUERY_SEGMENT = new Bounds(0, 0, 0, 8, 0, 0);
    private static final Descriptor NEAR = new Descriptor(1, true, 1, Envelope.EMPTY);

    @Test
    void disjointEvictionsPublishOneConservativeUncertaintyRow() {
        var farther = new Bounds(12, -1, -1, 13, 1, 1);
        var farthest = new Bounds(15, -3, -1, 16, 1, 2);
        var plan = plan(() -> true, omitted(2, farther), NEAR, omitted(3, farthest));
        var coverage = plan.boundEvictions(Descriptor::envelope, () -> true);

        assertEquals(List.of(NEAR), plan.detailed().stream().map(ActorCandidatePlanner.Candidate::source).toList());
        assertFalse(plan.discoveryStopped());
        assertFalse(coverage.unbounded());
        assertEquals(2, coverage.bounded());
        assertEquals(farther.union(farthest), coverage.bounds());
        assertFalse(coverage.bounds().intersects(QUERY_SEGMENT));

        var rows = new int[2 * SceneActorGeometry.STRIDE];
        ActorSceneIndex.writeAggregate(rows, 1, coverage.bounds(), Vec3.ZERO);
        var index = new ActorSceneIndex();
        assertTrue(index.build(rows, 1));
        index.writeHeader(rows, 1, 0, coverage.unbounded());
        assertEquals(0, rows[1]);
        assertEquals(1, rows[3]);
        assertEquals(1, rows[SceneActorGeometry.STRIDE + 8]);
    }

    @Test
    void submittedFeatureCanCrossTheQueryEvenWhenItsCollisionBoxRanksFar() {
        var state = new LeashState();
        state.start = new Vec3(15, -0.04, 0);
        state.end = new Vec3(6, -0.04, 0);
        state.offset = new Vec3(0, -0.04, 0);
        var leash = new LeashFeatureRenderer.Submit(new Matrix4f().translate(15, 0, 0), state);
        var lower = new Vector3f(Float.POSITIVE_INFINITY);
        var upper = new Vector3f(Float.NEGATIVE_INFINITY);
        assertTrue(new ActorEnvelopes().leash(leash, lower, upper));
        var leashEnvelope = new Bounds(lower.x, lower.y, lower.z, upper.x, upper.y, upper.z);
        var plan = plan(() -> true, NEAR, omitted(2, leashEnvelope));
        var coverage = plan.boundEvictions(Descriptor::envelope, () -> true);

        assertFalse(coverage.unbounded());
        assertTrue(coverage.bounds().intersects(QUERY_SEGMENT));
        assertTrue(coverage.bounds().intersects(new Bounds(0, 0.009, 0, 8, 0.009, 0)));
        var journal = new ActorChangeJournal(4);
        journal.begin();
        journal.add(0, coverage.bounds(), false);
        journal.finish(true);
        assertFalse(journal.unchangedSince(0, QUERY_SEGMENT));
    }

    @Test
    void unsupportedEvictionRequiresGlobalUncertainty() {
        var unknown = new Descriptor(2, false, 100, Envelope.UNBOUNDED);
        var plan = plan(() -> true, NEAR, unknown);
        var coverage = plan.boundEvictions(Descriptor::envelope, () -> true);

        assertFalse(plan.discoveryStopped());
        assertTrue(coverage.unbounded());
        assertEquals(1, coverage.unsupported());
        assertNull(coverage.bounds());

        var rows = new int[SceneActorGeometry.STRIDE];
        new ActorSceneIndex().writeHeader(rows, 0, 0, coverage.unbounded());
        assertEquals(1, rows[1]);
    }

    @Test
    void discoveryAndEnvelopeDeadlinesRemainIncomplete() {
        var far = omitted(2, new Bounds(12, -1, -1, 13, 1, 1));
        var scans = new AtomicInteger();
        var stoppedScan = plan(() -> scans.getAndIncrement() == 0, NEAR, far);
        assertTrue(stoppedScan.discoveryStopped());
        assertTrue(stoppedScan.evicted().isEmpty());

        var discovered = plan(() -> true, NEAR, far);
        var stoppedProbe = discovered.boundEvictions(Descriptor::envelope, () -> false);
        assertTrue(stoppedProbe.admissionStopped());
        assertTrue(stoppedProbe.unbounded());
    }

    @Test
    void evictedProbesShareTheActorStartBudget() {
        var plan = plan(() -> true, NEAR, omitted(2, QUERY_SEGMENT), omitted(3, QUERY_SEGMENT));
        var budget = new SceneCaptureBudget(() -> 0L, 10, 2, 0);
        assertTrue(budget.tryStartActor());

        var coverage = plan.boundEvictions(Descriptor::envelope, budget::tryStartActor);

        assertEquals(1, coverage.bounded());
        assertTrue(coverage.admissionStopped());
        assertTrue(coverage.unbounded());
    }

    private static ActorCoveragePlan<Descriptor> plan(BooleanSupplier hasTime, Descriptor... actors) {
        return ActorCandidatePlanner.plan(List.of(actors), actor ->
            new ActorCandidatePlanner.Candidate<>(actor, actor.id(), actor.near(), actor.distanceSquared()), 1, hasTime);
    }

    private static Descriptor omitted(int id, Bounds bounds) {
        return new Descriptor(id, false, 100, new Envelope(bounds, false));
    }

    private record Descriptor(int id, boolean near, double distanceSquared, Envelope envelope) {}
}
