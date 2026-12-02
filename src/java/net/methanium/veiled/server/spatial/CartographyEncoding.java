package net.methanium.veiled.server.spatial;

import java.util.IdentityHashMap;
import java.util.Map;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.server.MinecraftServer;

public final class CartographyEncoding {
    private static final Map<MinecraftServer, WorldIoExecutor> viewports = new IdentityHashMap<>();

    private CartographyEncoding() {}

    public static synchronized WorldIoExecutor viewport(MinecraftServer server) {
        return viewports.computeIfAbsent(server, ignored -> new WorldIoExecutor("Veiled-Cartography-Viewport", 32));
    }

    public static synchronized void stop(MinecraftServer server) {
        var viewport = viewports.remove(server);
        if (viewport != null) viewport.terminate();
    }
}
