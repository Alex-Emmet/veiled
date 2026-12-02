package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

final class SceneActorHistoryTest {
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
