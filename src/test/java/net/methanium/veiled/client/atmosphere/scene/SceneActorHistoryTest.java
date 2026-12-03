package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

final class SceneActorHistoryTest {
    @Test
    void actorArrivalMotionAndDepartureInvalidateBothEndpoints() {
        var changes = new ActorChangeJournal(8);
        var origin = new ActorChangeJournal.Bounds(21_000_000, 64, 0, 21_000_001, 66, 1);
        var moved = new ActorChangeJournal.Bounds(21_000_003, 64, 0, 21_000_004, 66, 1);
        var unrelated = new ActorChangeJournal.Bounds(21_000_006, 64, 0, 21_000_007, 66, 1);

        changes.begin();
        changes.add(1, origin, false);
        changes.finish(true);
        assertFalse(changes.unchangedSince(0, origin));
        long first = changes.revision();

        changes.begin();
        changes.add(1, moved, false);
        changes.finish(true);
        assertFalse(changes.unchangedSince(first, origin));
        assertFalse(changes.unchangedSince(first, moved));
        assertTrue(changes.unchangedSince(first, unrelated));
        long second = changes.revision();

        changes.begin();
        changes.finish(true);
        assertFalse(changes.unchangedSince(second, moved));
        assertTrue(changes.unchangedSince(second, origin));
    }

    @Test
    void lostIntervalsAndUnboundedChangesRejectUnrelatedBounds() {
        var changes = new ActorChangeJournal(1);
        var actor = new ActorChangeJournal.Bounds(0, 0, 0, 1, 1, 1);
        var unrelated = new ActorChangeJournal.Bounds(3, 0, 0, 4, 1, 1);

        for (int frame = 0; frame < 2; frame++) {
            changes.begin();
            changes.add(1, actor, false);
            changes.finish(true);
        }
        assertFalse(changes.unchangedSince(0, unrelated));
        assertTrue(changes.unchangedSince(1, unrelated));
        assertFalse(changes.unchangedSince(1, actor));

        long tracked = changes.revision();
        changes.begin();
        changes.finish(false);
        assertFalse(changes.unchangedSince(tracked, unrelated));
    }

    @Test
    void stableWorldPoseReusesHistoryAndSceneChangesInvalidateIt() {
        var history = new SceneActorHistory();
        var pose = new Matrix4f().translate(0, 0.25f, 0);

        frame(history, pose, 0, 1, 21_000_000);
        assertTrue(history.changed());
        assertFalse(history.blocked());

        frame(history, new Matrix4f(pose), 0, 1, 21_000_000);
        assertFalse(history.changed());

        frame(history, pose, 0, 1, 21_000_000.125);
        assertTrue(history.changed());
        frame(history, pose.rotateX(0.1f), 0, 1, 21_000_000.125);
        assertTrue(history.changed());
        frame(history, pose, 1, 1, 21_000_000.125);
        assertTrue(history.changed());
        frame(history, pose, 1, 2, 21_000_000.125);
        assertTrue(history.changed());

        history.begin();
        history.finish(false);
        assertTrue(history.blocked());
        frame(history, pose, 1, 2, 21_000_000.125);
        assertTrue(history.changed());
        assertFalse(history.blocked());

        history.begin();
        history.finish(true);
        assertTrue(history.changed());
    }

    private static void frame(SceneActorHistory history, Matrix4f pose, int light, int appearance, double x) {
        history.begin();
        int actor = history.beginActor();
        history.part(pose, light);
        history.finishActor(actor, 1, 1, appearance, x, 64, 0);
        history.finish(true);
    }
}
