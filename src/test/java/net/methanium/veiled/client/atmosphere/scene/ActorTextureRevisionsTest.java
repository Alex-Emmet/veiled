package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.renderpearl.api.textures.GpuTexture;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;

class ActorTextureRevisionsTest {
    @Test
    void uploadInvalidatesKnownContentUntilItCommits() {
        var skin = texture();
        var untracked = texture();
        try {
            assertFalse(ActorTextureRevisions.beginUpload(untracked));
            assertEquals(0, ActorTextureRevisions.current(untracked));
            ActorTextureRevisions.committed(skin);
            long first = ActorTextureRevisions.current(skin);
            assertTrue(first > 0);

            assertTrue(ActorTextureRevisions.beginUpload(skin));
            assertEquals(0, ActorTextureRevisions.current(skin));
            assertTrue(ActorTextureRevisions.beginUpload(skin));
            ActorTextureRevisions.committed(skin);
            assertTrue(ActorTextureRevisions.current(skin) > first);

            ActorTextureRevisions.closed(skin);
            assertEquals(0, ActorTextureRevisions.current(skin));
            assertFalse(ActorTextureRevisions.beginUpload(skin));
        } finally {
            ActorTextureRevisions.closed(skin);
        }
    }

    @Test
    void resourceReplacementDropsEarlierTextureOwnership() {
        var before = texture();
        var after = texture();
        ActorTextureRevisions.committed(before);
        long first = ActorTextureRevisions.current(before);
        ActorTextureRevisions.resourcesReplacing();

        try {
            ActorTextureRevisions.committed(after);
            assertEquals(0, ActorTextureRevisions.current(before));
            assertTrue(ActorTextureRevisions.current(after) > first);
        } finally {
            ActorTextureRevisions.closed(after);
        }
    }

    private static GpuTexture texture() {
        return (GpuTexture) Proxy.newProxyInstance(GpuTexture.class.getClassLoader(), new Class<?>[] {GpuTexture.class},
            (proxy, method, arguments) -> { throw new AssertionError(method.getName()); });
    }
}
