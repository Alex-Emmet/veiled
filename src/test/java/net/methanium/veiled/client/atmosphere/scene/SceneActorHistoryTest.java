package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.methanium.veiled.client.atmosphere.RendererContract;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

final class SceneActorHistoryTest {
    private static final int PART_STRIDE = RendererContract.SCENE_ACTOR_RIGID_ROW_WIDTH * 4;
    private static final int TRANSLATION = RendererContract.SCENE_ACTOR_PART_TRANSLATION_TEXEL * 4;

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

        assertFalse(frame(history, pose, 0, 1, 21_000_000));
        assertTrue(frame(history, new Matrix4f(pose), 0, 1, 21_000_000));
        assertFalse(frame(history, pose, 0, 1, 21_000_000.125));
        assertFalse(frame(history, pose.rotateX(0.1f), 0, 1, 21_000_000.125));
        assertFalse(frame(history, pose, 1, 1, 21_000_000.125));
        assertFalse(frame(history, pose, 1, 2, 21_000_000.125));

        history.begin();
        int unpublished = history.beginActor();
        history.part(pose, 2, 0, -2);
        assertFalse(history.finishActor(unpublished, 0, 1, 1, 2, 21_000_000.125, 64, 0, 1,
            new int[PART_STRIDE], true));
        assertTrue(frame(history, pose, 1, 2, 21_000_000.125));

        history.begin();
        history.commit();
        assertFalse(frame(history, pose, 1, 2, 21_000_000.125));
    }

    @Test
    void translationFollowsThePreviousPartAcrossReorderingAndRejectsCaptureGaps() {
        var history = new SceneActorHistory();
        var pose = new Matrix4f().translate(0, 0.25f, 0);
        var rows = new int[2 * PART_STRIDE];

        history.begin();
        int first = history.beginActor();
        history.part(pose, 0, 0, -2);
        history.finishActor(first, 1, 2, 1, 1, 21_000_000, 64, 0, 1, rows, true);
        assertEquals(0, rows[PART_STRIDE + TRANSLATION + 3]);
        history.commit();

        history.begin();
        int moved = history.beginActor();
        history.part(pose, 0, 0, -2);
        history.finishActor(moved, 0, 1, 1, 1, 21_000_000.125, 64, 0, 1, rows, true);
        assertEquals(-0.125f, Float.intBitsToFloat(rows[TRANSLATION]));
        assertEquals(2, rows[TRANSLATION + 3]);
        history.commit();

        history.begin();
        int afterGap = history.beginActor();
        history.part(pose, 0, 0, -2);
        history.finishActor(afterGap, 0, 1, 1, 1, 21_000_000.25, 64, 0, 1, rows, false);
        assertEquals(0, rows[TRANSLATION + 3]);
    }

    private static boolean frame(SceneActorHistory history, Matrix4f pose, int light, int appearance, double x) {
        history.begin();
        int actor = history.beginActor();
        history.part(pose, light, 0, -2);
        boolean unchanged = history.finishActor(actor, 0, 1, 1, appearance, x, 64, 0, 1, new int[PART_STRIDE], true);
        history.commit();
        return unchanged;
    }
}
