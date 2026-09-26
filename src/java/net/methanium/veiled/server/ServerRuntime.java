package net.methanium.veiled.server;

import java.util.IdentityHashMap;
import java.util.Map;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;

public final class ServerRuntime {
    private static final ServerNextTickQueue NEXT_TICK = new ServerNextTickQueue();
    private static final Map<MinecraftServer, GameManager> MANAGERS =
        new IdentityHashMap<>();

    private ServerRuntime() {}

    public static void register() {
        ServerTickEvents.START_SERVER_TICK.register(NEXT_TICK::runScheduled);
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            GameManager manager = MANAGERS.get(newPlayer.level().getServer());
            if (manager == null || !manager.restrictedPlayer(newPlayer)) {
                return;
            }

            net.methanium.veiled.Veiled.LOGGER.error(
                "Restricted Veiled player {} unexpectedly respawned",
                newPlayer.getGameProfile().name()
            );

            PlayerSafetyPolicy.enforce(newPlayer);
            manager.queuePlayerInitialization(newPlayer);
        });

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            MANAGERS.put(server, new GameManager(server, NEXT_TICK));
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var manager = MANAGERS.get(server);

            if (manager != null) {
                manager.tick();
            }
        });

        ServerPlayConnectionEvents.JOIN.register(
            (handler, sender, server) -> {
                GameManager manager = MANAGERS.get(server);

                if (manager != null) {
                    manager.queuePlayerInitialization(handler.getPlayer());
                }
            }
        );

        ServerPlayConnectionEvents.DISCONNECT.register(
            (handler, server) -> {
                GameManager manager = MANAGERS.get(server);

                if (manager != null) {
                    manager.onDisconnectEvent(handler.getPlayer());
                }
            }
        );

        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            MANAGERS.remove(server);
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            GameManager manager = MANAGERS.get(server);
            if (manager != null) manager.shutdown();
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

    public static GameManager find(MinecraftServer server) {
        return server == null ? null : MANAGERS.get(server);
    }
}
