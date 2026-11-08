package net.methanium.veiled.server;

import java.util.IdentityHashMap;
import java.util.Map;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;

public final class ServerRuntime {
    private static final Map<MinecraftServer, GameManager> MANAGERS =
        new IdentityHashMap<>();
    private static final Map<MinecraftServer, Long> tickStarted = new IdentityHashMap<>();

    private ServerRuntime() {}

    public static void register() {
        net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
            if (!net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking.canSend(handler,
                    net.methanium.veiled.network.payload.spatial.SpatialProtocolPayload.TYPE))
                handler.disconnect(net.minecraft.network.chat.Component.translatable("disconnect.veiled.spatial_protocol"));
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            var manager = MANAGERS.get(server);
            if (manager != null) manager.worldHost.invalidateEditorGeometry();
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            tickStarted.put(server, System.nanoTime());
            GameManager manager = MANAGERS.get(server);
            if (manager != null) {
                try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                        net.methanium.veiled.debug.performance.PerformanceStage.SERVER_QUEUED_TASKS)) {
                    manager.runNextTickTasks();
                }
            }
        });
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
            var manager = new GameManager(server);
            MANAGERS.put(server, manager);
            manager.startPublicLobby();
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var manager = MANAGERS.get(server);

            if (manager != null) {
                try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                        net.methanium.veiled.debug.performance.PerformanceStage.SERVER_VEILED_TICK)) {
                    manager.tick();
                }
            }
            var started = tickStarted.remove(server);
            if (started != null) net.methanium.veiled.debug.performance.PerformanceRegistry.shared.record(
                net.methanium.veiled.debug.performance.PerformanceStage.SERVER_TICK, System.nanoTime() - started);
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
            net.methanium.veiled.server.spatial.VoiceRoutingRegistry.closeServer(server);
            GameManager removed = MANAGERS.remove(server);
            tickStarted.remove(server);
            if (removed != null && removed.startup.activeMatch != null
                    && removed.startup.activeMatch.portalStates() != null)
                removed.startup.activeMatch.portalStates().release();
            if (net.methanium.veiled.debug.MemoryDiagnostics.enabled()) {
                net.methanium.veiled.Veiled.LOGGER.info(
                    "[MEM] server-stopped managerRemoved={} remainingManagers={}", removed != null, MANAGERS.size());
                net.methanium.veiled.debug.MemoryDiagnostics.logJvm("server-stopped");
            }
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            GameManager manager = MANAGERS.get(server);
            if (manager == null) return;
            try {
                manager.shutdown();
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Veiled cleanup failed while the server was stopping", failure);
            }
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
