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
        java.util.Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<MinecraftServer, Long> tickStarted = new IdentityHashMap<>();

    private ServerRuntime() {}

    public static void register() {
        net.methanium.veiled.server.hosting.HostedAdmissions.register();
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
            try {
                var context = net.methanium.veiled.server.hosting.HostedServerContexts.get(server);
                if (context != null) net.methanium.veiled.server.hosting.ManagedHostBootstrap.prepare(server, context);
                var manager = new GameManager(server, context);
                MANAGERS.put(server, manager);
                manager.startPublicLobby();
                manager.waitingVoice.refresh();
                manager.bindWaitingVoice(net.methanium.veiled.voice.WaitingVoiceBindings.take(server));
                if (context != null && !context.selectedMap().mapId().equals(manager.waitingConfig().mapId())) {
                    manager.selectMap(context.selectedMap().mapId(), !manager.configStore.waitingExists());
                }
            } catch (RuntimeException failure) {
                if (net.methanium.veiled.server.hosting.HostedServerContexts.get(server)==null) throw failure;
                net.methanium.veiled.server.hosting.HostedServerContexts.failed(server,failure);
                net.methanium.veiled.server.hosting.HostedAdmissions.locked(server,true);
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            net.methanium.veiled.server.hosting.HostedAdmissions.tick(server);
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
            net.methanium.veiled.server.hosting.HostedAdmissions.release(server);
            net.methanium.veiled.voice.WaitingVoiceBindings.stopped(server);
            net.methanium.veiled.server.hosting.HostedServerContexts.release(server);
            GameManager removed = MANAGERS.remove(server);
            if (removed != null) net.methanium.veiled.voice.VeiledVoiceRouting.clearRoom(removed.roomEpoch());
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
            var hosted=net.methanium.veiled.server.hosting.HostedServerContexts.get(server);
            if (hosted!=null) net.methanium.veiled.voice.hosting.HostedVoiceEndpoints.close(hosted.session());
            net.methanium.veiled.server.hosting.HostedAdmissions.stop(server);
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
