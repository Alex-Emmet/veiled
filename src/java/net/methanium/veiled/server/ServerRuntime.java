package net.methanium.veiled.server;

import java.util.IdentityHashMap;
import java.util.Map;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;

public final class ServerRuntime {
    private static final Map<MinecraftServer, GameManager> MANAGERS =
        new IdentityHashMap<>();

    private ServerRuntime() {}

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            MANAGERS.put(server, new GameManager(server));
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var manager = MANAGERS.get(server);

            if (manager != null) {
                manager.tick();
            }
        });

        ServerPlayConnectionEvents.JOIN.register(
            (handler, sender, server) -> {
                var manager = MANAGERS.get(server);

                if (manager != null) {
                    manager.onConnect(handler.getPlayer());
                }
            }
        );

        ServerPlayConnectionEvents.DISCONNECT.register(
            (handler, server) -> {
                var manager = MANAGERS.get(server);

                if (manager != null) {
                    manager.onDisconnect(handler.getPlayer());
                }
            }
        );

        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            MANAGERS.remove(server);
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            GameManager manager = MANAGERS.get(server);
            if (manager != null) manager.stopGame();
        });
    }

    public static GameManager get(MinecraftServer server) {
        var manager = MANAGERS.get(server);

        if (manager == null) {
            throw new IllegalStateException(
                "Veiled GameManager not initialized"
            );
        }

        return manager;
    }
}
