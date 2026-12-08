package net.methanium.veiled.server;

import net.methanium.veiled.server.assembly.FailedConstructionCleanup;
import net.methanium.veiled.server.hosting.HostedAdmissions;

import net.methanium.veiled.server.diagnostic.*;

import net.methanium.veiled.server.connection.*;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.infrastructure.information.FileInformationCandidateStore;
import net.minecraft.server.MinecraftServer;

public final class ServerRuntime {
    private static final Map<MinecraftServer, GameManager> MANAGERS =
        java.util.Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<MinecraftServer, FileInformationCandidateStore> INFORMATION_CANDIDATES =
        java.util.Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<MinecraftServer, Long> tickStarted = new IdentityHashMap<>();
    private static final Map<MinecraftServer, ServerDiagnostics> DIAGNOSTICS = java.util.Collections.synchronizedMap(new IdentityHashMap<>());

    public static FileInformationCandidateStore informationCandidates(MinecraftServer server) {
        return INFORMATION_CANDIDATES.computeIfAbsent(server, ignored -> new FileInformationCandidateStore());
    }

    static ServerDiagnostics diagnostics(MinecraftServer server) { return DIAGNOSTICS.get(server); }
    public static void recordFailure(MinecraftServer server, net.methanium.veiled.debug.performance.PerformanceStage stage,
            Throwable failure, java.util.UUID match) {
        try {
            var diagnostics = DIAGNOSTICS.get(server);
            if (diagnostics != null) diagnostics.failure(stage, failure, match);
        } catch (RuntimeException | LinkageError ignored) { }
    }

    public static void recordResolutionFailure(MinecraftServer server, java.util.UUID match,
            net.methanium.veiled.game.mechanics.resolution.ResolutionObserver.Failure failure) {
        try {
            var diagnostics = DIAGNOSTICS.get(server);
            if (diagnostics != null) diagnostics.resolutionFailure(match, failure);
        } catch (RuntimeException | LinkageError ignored) { }
    }

    public static void recordEditorPreparationFailure(MinecraftServer server, Throwable failure,
            ServerDiagnostics.EditorPreparation editor) {
        try {
            var diagnostics = DIAGNOSTICS.get(server);
            if (diagnostics != null) diagnostics.editorPreparationFailure(failure, editor);
        } catch (RuntimeException | LinkageError ignored) { }
    }

    private ServerRuntime() {}

    public static void register() {
        net.methanium.veiled.server.hosting.HostedAdmissions.register();
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            requireReleasedPrimarySave(server);
            net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap.beforeLevelsOpen(server);
        });
        net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
            if (!net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking.canSend(handler,
                    net.methanium.veiled.network.payload.spatial.SpatialProtocolPayload.TYPE))
                handler.disconnect(net.minecraft.network.chat.Component.translatable("disconnect.veiled.spatial_protocol"));
            else if (!net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking.canSend(handler,
                    net.methanium.veiled.network.payload.spatial.BoundaryProtocolPayload.TYPE)
                    && !net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking.canSend(handler,
                        net.methanium.veiled.network.payload.spatial.BoundaryProtocolV2Payload.TYPE))
                handler.disconnect(net.minecraft.network.chat.Component.translatable("disconnect.veiled.boundary_protocol"));
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            var manager = MANAGERS.get(server);
            if (manager != null) manager.worldHost.invalidateEditorGeometry();
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            tickStarted.put(server, System.nanoTime());
            var diagnostics = DIAGNOSTICS.get(server);
            if (diagnostics != null) diagnostics.started();
            GameManager manager = MANAGERS.get(server);
            if (manager != null) {
                try (var ignored = diagnostics == null ? null : diagnostics.enter(
                        net.methanium.veiled.debug.performance.PerformanceStage.SERVER_QUEUED_TASKS)) {
                    manager.runNextTickTasks();
                }
            }
        });
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> {
            var manager = MANAGERS.get(destination.getServer());
            if (manager != null) manager.scenes().changedLevel(player);
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            GameManager manager = MANAGERS.get(newPlayer.level().getServer());
            if (manager == null) return;
            boolean pending = manager.connections().replacePendingPlayer(oldPlayer, newPlayer);
            boolean restricted = manager.connections().restrictedPlayer(newPlayer);
            boolean managedScene = manager.spatialContexts().hasAttachment(oldPlayer)
                || manager.scenes().hasPendingPlacement(oldPlayer)
                || manager.scenes().ownsFallbackPlacement(oldPlayer)
                || manager.previews().owns(oldPlayer)
                || manager.publicLobby().readyLobby().map(lobby -> lobby.ownsOccupant(oldPlayer)).orElse(false);
            if (!restricted && !managedScene && !manager.spatialContexts().hasConnection(oldPlayer)) return;

            if (restricted) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Restricted Veiled player {} unexpectedly respawned",
                    newPlayer.getGameProfile().name()
                );
            }

            if (restricted || managedScene) PlayerSafetyPolicy.enforce(newPlayer);
            manager.playerReplaced(oldPlayer, newPlayer, (restricted || managedScene) && !pending);
        });

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            net.methanium.veiled.infrastructure.voice.VoiceServerReadiness.register(server);
            var diagnostics = new ServerDiagnostics(server);
            DIAGNOSTICS.put(server, diagnostics);
            net.methanium.veiled.telemetry.TelemetryHub.registerThread(Thread.currentThread(), "server");
            telemetryEvent("server.started");
            try {
                var context = net.methanium.veiled.server.hosting.HostedServerContexts.get(server);
                if (context != null) net.methanium.veiled.server.hosting.ManagedHostBootstrap.prepare(server, context);
                if (net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap.find(server) != null)
                    net.methanium.veiled.infrastructure.world.runtime.Minecraft263PrimaryLobbyAdapter.initializeBeforeAdmission(server);
                var manager = net.methanium.veiled.server.assembly.GameManagerAssembly.create(server, context);
                MANAGERS.put(server, manager);
                manager.atmosphere().bootstrap();
                manager.startHostedAdvertisement();
                manager.publicLobby().start();
                manager.waitingVoice.refresh();
                manager.bindWaitingVoice(net.methanium.veiled.infrastructure.voice.WaitingVoiceBindings.take(server));
                net.methanium.veiled.server.hosting.lan.DedicatedLanAdvertising.start(server);
                diagnostics.running();
            } catch (RuntimeException failure) {
                diagnostics.failure(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_MATCH_STARTUP, failure);
                if (net.methanium.veiled.server.hosting.HostedServerContexts.get(server)==null) throw failure;
                net.methanium.veiled.server.hosting.HostedServerContexts.failed(server,failure);
                net.methanium.veiled.server.hosting.HostedAdmissions.locked(server,true);
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            try {
                if (server.getPlayerList() != null) {
                    net.methanium.veiled.server.connection.MinecraftPlayerDataSave.forServer(server).veiled$advanceFinalCaptures();
                }
                FailedConstructionCleanup.advance(server);
                net.methanium.veiled.server.hosting.lan.DedicatedLanAdvertising.tick(server);
                net.methanium.veiled.server.hosting.HostedAdmissions.tick(server);
                var manager = MANAGERS.get(server);

                if (manager != null) {
                    try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                            net.methanium.veiled.debug.performance.PerformanceStage.SERVER_VEILED_TICK)) {
                        manager.spatialContexts().publish(server);
                        manager.boundaries().flush();
                        manager.tick();
                        manager.boundaries().refreshAll();
                        manager.publishLanListing();
                    }
                }
                var candidates = INFORMATION_CANDIDATES.get(server);
                if (candidates != null) candidates.tickCleanup();
            } finally {
                var started = tickStarted.remove(server);
                if (started != null) {
                    try {
                        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.record(
                            net.methanium.veiled.debug.performance.PerformanceStage.SERVER_TICK, System.nanoTime() - started);
                    } catch (RuntimeException | LinkageError ignored) {
                        // Timing must not replace an application failure.
                    }
                }
                var diagnostics = DIAGNOSTICS.get(server);
                if (diagnostics != null) diagnostics.completed();
            }
        });

        ServerPlayConnectionEvents.JOIN.register(
            (handler, sender, server) -> {
                GameManager manager = MANAGERS.get(server);

                if (manager != null) {
                    manager.participantNetwork().join(handler.getPlayer(), ((net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess) handler).veiled$connection());
                    manager.atmosphere().sendTo(handler.getPlayer());
                    manager.connections().queuePlayerInitialization(handler.getPlayer());
                }
            }
        );

        ServerPlayConnectionEvents.DISCONNECT.register(
            (handler, server) -> {
                var player = handler.getPlayer();
                var connection = ((net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess) handler).veiled$connection();
                server.execute(() -> {
                    var manager = MANAGERS.get(server);
                    if (manager == null) return;

                    var playerId = player.getUUID();
                    manager.participantNetwork().disconnect(playerId, connection);
                    var current = server.getPlayerList().getPlayer(playerId);
                    if (current == null || current == player) manager.onDisconnectEvent(player);
                });
            }
        );

        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            var manager = MANAGERS.get(server);
            var stop = stopOperation(server);
            net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap.clearStartup(server);
            net.methanium.veiled.infrastructure.voice.VoiceServerReadiness.unregister(server);
            net.methanium.veiled.server.hosting.lan.DedicatedLanAdvertising.stop(server);
            var diagnostics = DIAGNOSTICS.remove(server);
            if (diagnostics != null) diagnostics.close();
            try {
                net.methanium.veiled.server.spatial.VoiceRoutingRegistry.closeServer(server);
                net.methanium.veiled.infrastructure.voice.WaitingVoiceBindings.stopped(server);
                settleStoppedServer(server, manager, stop);
                tickStarted.remove(server);
                if (net.methanium.veiled.debug.MemoryDiagnostics.enabled()) {
                    net.methanium.veiled.Veiled.LOGGER.info(
                        "[MEM] server-stopped managerRemoved={} remainingManagers={}", MANAGERS.get(server) != manager, MANAGERS.size());
                    net.methanium.veiled.debug.MemoryDiagnostics.logJvm("server-stopped");
                }
            } finally {
                telemetryEvent("server.stopped");
                net.methanium.veiled.telemetry.TelemetryHub.unregisterThread(Thread.currentThread());
                if (server.isDedicatedServer() && FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER) {
                    var attempt = net.methanium.veiled.telemetry.TelemetryHub.requestClose();
                    if (attempt.tryBeginOwnerQuiescence()) attempt.completeOwnerQuiescence(net.methanium.veiled.telemetry.OwnerQuiescenceOutcome.COMPLETED);
                    net.methanium.veiled.telemetry.TelemetryHub.finishClose(attempt);
                }
            }
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var diagnostics = DIAGNOSTICS.get(server);
            net.methanium.veiled.server.hosting.lan.DedicatedLanAdvertising.stop(server);
            if (diagnostics != null) diagnostics.stopping();
            var hosted=net.methanium.veiled.server.hosting.HostedServerContexts.get(server);
            if (hosted!=null) net.methanium.veiled.infrastructure.voice.hosting.HostedVoiceEndpoints.close(hosted.session());
            net.methanium.veiled.server.hosting.HostedAdmissions.stop(server);
            var stop = stopOperation(server);
            if (server.getPlayerList() != null) {
                net.methanium.veiled.server.connection.MinecraftPlayerDataSave.forServer(server).veiled$persistence().closeAdmission();
            }
            FailedConstructionCleanup.drain(server, stop.deadline());
            GameManager manager = MANAGERS.get(server);
            if (manager == null) return;
            try {
                manager.shutdown();
            } catch (RuntimeException failure) {
                if (diagnostics != null) diagnostics.failure(net.methanium.veiled.debug.performance.PerformanceStage.STORAGE_CLOSE, failure);
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Veiled cleanup failed while the server was stopping", failure);
            }
        });
    }

    private static final java.util.Map<MinecraftServer, net.methanium.veiled.server.lifecycle.ServerStopOperation> STOPS =
        java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    static net.methanium.veiled.server.lifecycle.ServerStopOperation stopOperation(MinecraftServer server) {
        return STOPS.computeIfAbsent(server, key -> {
            var manager = MANAGERS.get(key);
            var budget = java.time.Duration.ofMillis(manager == null ? 5_000 : manager.shutdownBudgetMillis());
            return new net.methanium.veiled.server.lifecycle.ServerStopOperation(server,
                net.methanium.veiled.server.lifecycle.ShutdownDeadline.after(budget, System::nanoTime), primaryStorage(key));
        });
    }

    private static void requireReleasedPrimarySave(MinecraftServer server) {
        var path = net.methanium.veiled.server.lifecycle.ServerStopOperation.primarySavePath(primaryStorage(server));
        synchronized (STOPS) {
            var owner = STOPS.values().stream().filter(stop -> stop.ownsPrimarySave(path)).findFirst();
            if (owner.isPresent()) {
                throw new IllegalStateException("Primary save release remains unresolved: " + path
                    + " (" + owner.get().report() + ")");
            }
        }
    }

    private static net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess primaryStorage(MinecraftServer server) {
        return ((net.methanium.veiled.mixin.persistence.MinecraftServerWorldAccess) server).veiled$storageAccess();
    }

    public static void finishOwnerThreadStop(MinecraftServer server) {
        var stop = stopOperation(server);
        var manager = MANAGERS.get(server);
        stop.finishOwnerThread(() -> {
            FailedConstructionCleanup.advance(server);
            if (!FailedConstructionCleanup.settled(server)) return null;
            var playerData = stop.playerData();
            var completion = manager == null ? null : manager.finishShutdown(playerData, stop.deadline());
            if (manager != null && completion == null) return null;
            var construction = FailedConstructionCleanup.detachStorage(server);
            if (manager == null) {
                return net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyBootstrap.releaseAfter(
                    server, CompletableFuture.allOf(playerData, construction));
            }
            return CompletableFuture.allOf(completion.settled(), construction);
        });
    }

    public static void closePrimarySave(MinecraftServer server,
            net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess storage) {
        finishOwnerThreadStop(server);
        stopOperation(server).closePrimarySave(storage);
    }

    private static void settleStoppedServer(MinecraftServer server, GameManager manager,
            net.methanium.veiled.server.lifecycle.ServerStopOperation stop) {
        var context = net.methanium.veiled.server.hosting.HostedServerContexts.get(server);
        var released = stop.releaseFinalResources(() -> {
            var dependencies = CompletableFuture.allOf(stop.settled(), stop.playerData(), closeInformationCandidates(server, manager));
            return HostedAdmissions.releaseAfter(server, context, dependencies).thenRun(() -> {
                synchronized (MANAGERS) {
                    if (MANAGERS.get(server) != manager || !HostedAdmissions.finishRelease(server, context)) {
                        throw new IllegalStateException("Server ownership changed during final release");
                    }
                    MANAGERS.remove(server, manager);
                }
                STOPS.remove(server, stop);
            });
        });
        released.whenComplete((ignored, failure) -> {
            if (failure != null) {
                net.methanium.veiled.Veiled.LOGGER.error("Server shutdown retained save ownership", failure);
            }
        });
        if (server.isDedicatedServer()) {
            server.managedBlock(() -> released.isDone() || stop.phase() == net.methanium.veiled.server.lifecycle.ServerStopOperation.Phase.BLOCKED);
        }
    }

    private static CompletableFuture<Void> closeInformationCandidates(MinecraftServer server, GameManager manager) {
        var candidates = INFORMATION_CANDIDATES.get(server);
        var readers = manager == null ? CompletableFuture.<Void>completedFuture(null) : manager.recaps().drain();
        if (candidates == null) return readers;

        var closed = candidates.shutdownAfter(readers).whenComplete((ignored, failure) -> {
            if (failure == null) INFORMATION_CANDIDATES.remove(server, candidates);
            else net.methanium.veiled.Veiled.LOGGER.error("Candidate spill shutdown remains unresolved", failure);
        });
        return CompletableFuture.allOf(readers, closed);
    }

    private static void telemetryEvent(String category) {
        try {
            var runtime = net.methanium.veiled.telemetry.TelemetryHub.runtime();
            if (runtime != null) runtime.submit(net.methanium.veiled.telemetry.TelemetryObservation.info(category, Map.of("runtime", "server")));
        } catch (RuntimeException | LinkageError ignored) { }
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
