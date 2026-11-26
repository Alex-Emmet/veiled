package net.methanium.veiled.client.screen.cartography.render;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class MapRenderWorker {
    static final WorldIoExecutor shared = new WorldIoExecutor("Veiled-Cartography-Render", 3);

    static {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> shared.terminate());
    }

    private MapRenderWorker() {}
}
