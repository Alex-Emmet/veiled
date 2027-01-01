package net.methanium.veiled.client.hosting.minecraft;

import net.methanium.veiled.client.setup.*;

import java.net.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.client.setup.ClientLobbySetupAccessState;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.hosting.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

public final class Minecraft263HostingAdapter {
    private static final Map<String, Minecraft263HostingAdapter> LAUNCHES = new HashMap<>();
    private final HostedServerContext context;
    private final String save;
    private final CompletableFuture<IntegratedServer> ready = new CompletableFuture<>();
    private final long started = System.nanoTime();
    private IntegratedServer server;
    private boolean cancelled;
    private ManagedTransportSaveLease saveLease;
    private net.minecraft.world.level.storage.LevelStorageSource levelStorage;

    public Minecraft263HostingAdapter(HostedServerContext context) {
        this.context = context;
        save = "veiled-host-" + context.session().id().value();
    }
    public CompletableFuture<IntegratedServer> start(Screen parent) {
        Minecraft client = Minecraft.getInstance();
        if (client.getSingleplayerServer() != null || client.player != null || !client.allowsMultiplayer()) throw new IllegalStateException("Another world is active");
        synchronized (LAUNCHES) {
            if (!LAUNCHES.isEmpty()) throw new IllegalStateException("A managed launch is still pending");
            LAUNCHES.put(save, this);
        }
        levelStorage=client.getLevelSource();
        net.methanium.veiled.client.hosting.PrivateHosting.content().supply(() -> ManagedTransportSaveLease.create(levelStorage.getBaseDir(),
            net.methanium.veiled.client.hosting.PrivateHosting.storageRoot().resolve("transport-saves"),context.session().id().value()))
            .whenComplete((lease,failure) -> client.execute(() -> {
        if(failure!=null){fail(new IllegalStateException("Cannot create managed transport save ownership",failure));return;}
        saveLease=lease;
        if(cancelled){cleanupSave();return;}
        try {
            var settings = new LevelSettings("Veiled private host", GameType.ADVENTURE,
                new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, true), false, WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(save, settings, new WorldOptions(0, false, false),
                registries -> registries.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), parent);
            if (server == null) fail(new IllegalStateException("Managed world creation was cancelled"));
        } catch (RuntimeException startFailure) { fail(startFailure); }
        }));
        return ready;
    }
    public static void constructed(String save, IntegratedServer server) {
        Minecraft263HostingAdapter launch;
        synchronized (LAUNCHES) { launch = LAUNCHES.get(save); }
        if (launch == null) return;
        launch.server = server;
        HostedServerContexts.bind(server, launch.context);
    }
    public static void stopped(MinecraftServer server) {
        synchronized (LAUNCHES) {
            var retired=LAUNCHES.values().stream().filter(launch -> launch.server==server).toList();
            LAUNCHES.values().removeIf(launch -> launch.server==server);
            retired.forEach(Minecraft263HostingAdapter::cleanupSave);
        }
    }
    public static void recoverSaves(){
        var storage=Minecraft.getInstance().getLevelSource();
        net.methanium.veiled.client.hosting.PrivateHosting.content().run(() -> ManagedTransportSaveLease.recover(storage,
            net.methanium.veiled.client.hosting.PrivateHosting.storageRoot().resolve("transport-saves")))
            .exceptionally(failure -> {net.methanium.veiled.Veiled.LOGGER.warn("Managed transport save cleanup will retry on next launch",failure);return null;});
    }
    private void cleanupSave(){
        if(saveLease==null)return;var lease=saveLease;saveLease=null;
        net.methanium.veiled.client.hosting.PrivateHosting.content().run(() -> lease.cleanup(levelStorage))
            .exceptionally(failure -> {net.methanium.veiled.Veiled.LOGGER.warn("Managed transport save remains locked or unavailable; cleanup will retry next launch",failure);return null;});
    }
    public void tick() {
        Minecraft client = Minecraft.getInstance();
        if (cancelled) {
            if (server != null && client.getSingleplayerServer() == server) stop();
            return;
        }
        if (server!=null && HostedServerContexts.failure(server)!=null) { fail(HostedServerContexts.failure(server)); return; }
        if (!ready.isDone() && server != null && client.getSingleplayerServer() != server) {
            fail(new IllegalStateException("Managed world closed before it was ready"));
            return;
        }
        if (!ready.isDone() && System.nanoTime() - started > Duration.ofMinutes(3).toNanos()) {
            fail(new IllegalStateException("Managed world startup timed out"));
            return;
        }
        if (!ready.isDone() && server != null && client.getSingleplayerServer() == server && client.player != null
                && net.methanium.veiled.client.setup.ClientRoomState.view() != null && ServerRuntime.find(server) != null
                && net.methanium.veiled.client.setup.ClientRoomState.view().roomEpoch().equals(ServerRuntime.get(server).roomEpoch())
                && net.methanium.veiled.client.setup.ClientRoomState.view().capabilities().manageSharing()
                && HostedServerContexts.get(server) == context && client.player.getUUID().equals(context.owner())) {
            ready.complete(server);
        }
    }
    private void fail(RuntimeException failure) { ready.completeExceptionally(failure); cancel(); }
    public void cancel() {
        cancelled = true;
        if (server == null) {
            synchronized (LAUNCHES) { LAUNCHES.remove(save, this); }
            context.source().requestRelease().whenComplete((ignored, failure) -> {
                if (failure != null) net.methanium.veiled.Veiled.LOGGER.warn("Could not release the cancelled host package", failure);
            });
            cleanupSave();
        } else if (Minecraft.getInstance().getSingleplayerServer() == server) stop();
    }
    public void stop() {
        Minecraft client = Minecraft.getInstance();
        if (server != null && client.getSingleplayerServer() == server && HostedServerContexts.get(server) == context) {
            HostedAdmissions.stop(server);
            client.disconnectFromWorld(net.minecraft.network.chat.Component.translatable("hosting.veiled.stopped"));
        }
    }
    public static InetSocketAddress publish(IntegratedServer server) throws java.io.IOException {
        try {
            if (!net.methanium.veiled.mixin.hosting.HostingLoginAccess.class.isAssignableFrom(net.minecraft.server.network.ServerLoginPacketListenerImpl.class)) {
                throw new java.io.IOException("The private login adapter is unavailable");
            }
            Class.forName("net.minecraft.server.network.ServerLoginPacketListenerImpl$1");
        } catch (ClassNotFoundException missing) { throw new java.io.IOException("The private account verifier is unavailable",missing); }
        for (int attempt = 0; attempt < 3; attempt++) {
            int port;
            try (var reservation = new ServerSocket(0)) { port = reservation.getLocalPort(); }
            if (server.publishServer(MinecraftServer.MultiplayerScope.LAN, false, port)) {
                return new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getPort());
            }
        }
        throw new java.io.IOException("Could not bind the managed game listener");
    }
}
