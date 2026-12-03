package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.renderpearl.api.textures.GpuTexture;
import java.util.IdentityHashMap;
import java.util.Map;

public final class ActorTextureRevisions {
    private static final Map<GpuTexture, Long> versions = new IdentityHashMap<>();
    private static long revision;

    private ActorTextureRevisions() {}

    public static void committed(GpuTexture texture) {
        versions.put(texture, revision = Math.incrementExact(revision));
    }

    public static boolean beginUpload(GpuTexture texture) {
        return versions.replace(texture, 0L) != null;
    }

    static long current(GpuTexture texture) {
        return versions.getOrDefault(texture, 0L);
    }

    public static void closed(GpuTexture texture) {
        versions.remove(texture);
    }

    public static void resourcesReplacing() {
        versions.clear();
    }
}
