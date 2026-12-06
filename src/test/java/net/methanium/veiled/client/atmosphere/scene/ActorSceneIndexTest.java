package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.methanium.veiled.client.atmosphere.RendererContract;
import org.junit.jupiter.api.Test;

final class ActorSceneIndexTest {
    private static final long NODE_BYTES = RendererContract.SCENE_ACTOR_INDEX_WIDTH * 4L * Integer.BYTES;

    @Test
    void keepsUnchangedLinksAndUploadsOnlyChangedBounds() {
        var index = new ActorSceneIndex();
        var rows = new int[SceneActorGeometry.STRIDE * 3];
        actor(rows, 1, 4, 0, 3);
        actor(rows, 2, 5, 6, 9);

        assertTrue(index.prepare(rows, 2));
        assertEquals(3 * NODE_BYTES, index.uploadBytes());
        index.commit();
        assertTrue(index.prepare(rows, 2));
        assertEquals(0, index.uploadBytes());

        // The moved actor retains its leaf link even when it crosses its sibling.
        for (int lower : new int[]{1, 10}) {
            actor(rows, 1, 4, lower, lower + 3);
            assertTrue(index.prepare(rows, 2));
            assertEquals(2 * NODE_BYTES, index.uploadBytes());
            index.commit();
        }

        actor(rows, 1, 6, 10, 13);
        assertTrue(index.prepare(rows, 2));
        assertEquals(2 * NODE_BYTES, index.uploadBytes());
    }

    @Test
    void invalidBoundsInvalidateTheWholeIndex() {
        var index = new ActorSceneIndex();
        var rows = new int[SceneActorGeometry.STRIDE * 2];
        actor(rows, 1, 4, 0, 3);
        assertTrue(index.prepare(rows, 1));
        index.commit();
        actor(rows, 1, 4, Float.NaN, 3);
        assertFalse(index.prepare(rows, 1));
        actor(rows, 1, 4, 0, 3);
        assertTrue(index.prepare(rows, 1));
        assertEquals(NODE_BYTES, index.uploadBytes());
    }

    private static void actor(int[] rows, int row, int key, float lower, float upper) {
        int offset = row * SceneActorGeometry.STRIDE;
        SceneActorGeometry.store(rows, offset, lower, 0, 0, 0);
        SceneActorGeometry.store(rows, offset + 4, upper, 1, 1, 0);
        rows[offset + RendererContract.SCENE_ACTOR_IDENTITY_TEXEL * 4] = key;
    }
}
