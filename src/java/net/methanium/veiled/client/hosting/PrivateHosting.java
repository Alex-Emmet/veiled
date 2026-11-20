package net.methanium.veiled.client.hosting;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.admission.JoinRoute;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.methanium.veiled.hosting.protocol.session.SessionKey;
import net.methanium.veiled.hosting.protocol.session.SharingMode;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.methanium.veiled.client.VeiledServerConnection;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.hosting.HostingConfiguration;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.network.payload.hosting.*;
import net.methanium.veiled.infrastructure.voice.hosting.ClientHostedVoiceBridge;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;

public final class PrivateHosting {
    private static final WorldIoExecutor CONTENT=new WorldIoExecutor("Veiled-Content",4);
    private static final WorldIoExecutor LOOKUPS=new WorldIoExecutor("Veiled-Directory-Lookups",4);
    private static final WorldIoExecutor JOINS=new WorldIoExecutor("Veiled-Guest-Joins",4);
    private static final WorldIoExecutor NETWORK=new WorldIoExecutor("Veiled-Private-Network",16);
    private static final Path STORAGE=net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("veiled-hosting").toAbsolutePath().normalize();
    private static final InstalledPackageRegistry PACKAGES=new InstalledPackageRegistry(STORAGE.resolve("packages"));
    private static HostingConfiguration configuration;
    private static volatile GuestAttempt guest;
    private static HostController host;
    private PrivateHosting() {}
    public static void register() {
        configuration=HostingConfiguration.load();
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> net.methanium.veiled.client.hosting.minecraft.Minecraft263HostingAdapter.recoverSaves());
        net.methanium.veiled.hosting.HostCompatibility.current(java.util.List.of("minecraft:overworld"));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(
            net.methanium.veiled.client.hosting.minecraft.Minecraft263HostingAdapter::stopped);
        net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client,screen,width,height) -> {
            HostController active=host;
            if (active==null || active.state()!=HostController.State.RUNNING || client.getSingleplayerServer()!=active.server()) return;
            if (screen instanceof net.minecraft.client.gui.screens.WorldOptionsScreen) {
                openControls(new PauseScreen(true)); return;
            }
            if (!(screen instanceof PauseScreen)) return;
            var widgets=net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen);
            var replace=widgets.stream().filter(widget -> widget.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                && text.getKey().equals("options.worldOptions.button")).findFirst().orElse(null);
            if (replace!=null) {
                widgets.remove(replace);
                widgets.add(net.minecraft.client.gui.components.Button.builder(Component.translatable("hosting.veiled.controls"),ignored -> openControls(screen))
                    .bounds(replace.getX(),replace.getY(),replace.getWidth(),replace.getHeight()).build());
            }
        });
        ClientConfigurationNetworking.registerGlobalReceiver(HostingChallengePayload.TYPE,(payload,network) -> {
            GuestAttempt attempt=guest;
            try (var in=new DataInputStream(new ByteArrayInputStream(payload.data()))) {
                SessionKey key=HostingProtocol.session(in); HostingProtocol.uuid(in); var offered=HostingProtocol.compatibility(in); HostingProtocol.end(in);
                if (attempt==null || attempt.closed() || !attempt.expected().key().equals(key)
                        || !HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()).accepts(offered,attempt.route())) throw new IOException("Private host identity changed");
                network.responseSender().sendPacket(new HostingResponsePayload(payload.data()));
            } catch (IOException | RuntimeException failure) { network.responseSender().disconnect(Component.translatable("hosting.veiled.incompatible")); if (attempt!=null) attempt.close(); }
        });
        ClientHostedVoiceBridge.install(event -> { GuestAttempt active=guest; if (active!=null) active.initializing(event); });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (host!=null) host.tick();
            net.methanium.veiled.client.hosting.admission.HostAdmissionPresenter.tick();
            GuestAttempt active=guest;
            if (active!=null && active.handedOff() && !active.bound() && !(client.gui.screen() instanceof ConnectScreen) && client.player==null) active.close();
        });
    }
    private static java.util.concurrent.CompletableFuture<Void> shutdown;
    private static boolean stopping;

    public static java.util.concurrent.CompletableFuture<Void> quiesce() {
        if (shutdown != null) return shutdown;
        var result = new java.util.concurrent.CompletableFuture<Void>();
        shutdown = result;
        stopping = true;
        var cleanup = new java.util.ArrayList<java.util.concurrent.CompletableFuture<Void>>();
        for (Runnable owner : java.util.List.<Runnable>of(
                () -> { if (host != null) host.close(); },
                () -> { if (guest != null) guest.close(); },
                () -> ClientHostedVoiceBridge.install(event -> { }))) {
            try { owner.run(); }
            catch (RuntimeException | LinkageError failure) { cleanup.add(java.util.concurrent.CompletableFuture.failedFuture(failure)); }
        }
        for (var executor : java.util.List.of(CONTENT, LOOKUPS, JOINS, NETWORK)) {
            try { cleanup.add(executor.terminate()); }
            catch (RuntimeException | LinkageError failure) { cleanup.add(java.util.concurrent.CompletableFuture.failedFuture(failure)); }
        }
        java.util.concurrent.CompletableFuture.allOf(cleanup.toArray(java.util.concurrent.CompletableFuture[]::new))
            .whenComplete((ignored, failure) -> {
                if (failure == null) result.complete(null);
                else result.completeExceptionally(failure);
            });
        return result;
    }

    public static HostingConfiguration configuration() { if (configuration==null) configuration=HostingConfiguration.load(); return configuration; }
    public static Path storageRoot() { return STORAGE; }
    public static Path packageRoot() { return STORAGE.resolve("packages"); }
    public static InstalledPackageRegistry packages() { return PACKAGES; }
    public static WorldIoExecutor content() { return CONTENT; }
    public static WorldIoExecutor network() { return NETWORK; }
    public static HostController host() { return host; }
    public static void openControls(Screen requestedParent) {
        var client = Minecraft.getInstance();
        var active = host;
        var room = ClientRoomState.view();
        if (active == null || active.state() != HostController.State.RUNNING || !active.ownsCurrentClientSession()
                || client.getSingleplayerServer() != active.server()
                || room == null || !room.capabilities().manageSharing()) return;
        Screen parent = requestedParent;
        if (RoomNavigation.required()) {
            var roomRoot = RoomNavigation.root();
            if (parent != roomRoot && !RoomNavigation.permitted(parent)) parent = roomRoot;
        }
        client.gui.setScreen(RoomNavigation.child(parent, new HostControlsScreen(parent, active)));
    }
    public static boolean busy() { return guest!=null && !guest.closed() || host!=null && host.state()!=HostController.State.CLOSED && host.state()!=HostController.State.FAILED; }
    public static void startHost(net.methanium.veiled.hosting.catalogue.release.MapRelease release,SharingMode mode,AdmissionPolicy policy,Screen parent) {
        startHost(new net.methanium.veiled.hosting.HostLaunchRequest(java.util.UUID.randomUUID(),
            net.methanium.veiled.hosting.HostLaunchRequest.LaunchMode.HOST_SELECTED, release,
            net.methanium.veiled.hosting.HostLaunchRequest.OverridePolicy.PRESERVE), mode, policy, parent);
    }
    public static void startHost(net.methanium.veiled.hosting.HostLaunchRequest request,SharingMode mode,AdmissionPolicy policy,Screen parent) {
        if (stopping || busy() || !Minecraft.getInstance().allowsMultiplayer()) return;
        host=new HostController(request,mode,policy,parent); host.start();
    }
    public static WorldIoExecutor.CancellableSubmission<Optional<SessionDescriptor>> lookup(JoinCode code) {
        var owner = new net.methanium.veiled.hosting.transport.OwnedResources();
        var config = configuration();
        var work = LOOKUPS.submitCancellable(() -> {
            try (owner) { return RelayDirectoryClient.lookup(config, code, owner); }
        }, owner::close);
        if (!work.admitted()) owner.close();
        return work;
    }
    public static void join(Screen parent,JoinCode code,SessionDescriptor expected,InetSocketAddress direct,BooleanSupplier current) {
        join(parent, code, expected, direct, current, () -> {});
    }
    public static void join(Screen parent,JoinCode code,SessionDescriptor expected,InetSocketAddress direct,BooleanSupplier current,Runnable handedOff) {
        if (stopping || busy() || !Minecraft.getInstance().allowsMultiplayer()) return;
        var attempt=new GuestAttempt(expected,direct==null?JoinRoute.RELAY:JoinRoute.DIRECT_LAN); guest=attempt;
        var owner=net.methanium.veiled.client.session.ClientRoomSession.begin(attempt);
        JOINS.run(() -> { if (direct==null) attempt.openRelay(configuration(),code); else attempt.direct(direct); })
            .whenComplete((ignored,failure) -> Minecraft.getInstance().execute(() -> {
                if (failure!=null || !current.getAsBoolean() || attempt.closed() || guest!=attempt
                        || !net.methanium.veiled.client.session.ClientRoomSession.ownsAttempt(owner,attempt)) {
                    attempt.close();
                    if (failure!=null && current.getAsBoolean()) Minecraft.getInstance().gui.setScreen(new DisconnectedScreen(parent,Component.translatable("connect.failed"),Component.translatable("hosting.veiled.join_failed")));
                    return;
                }
                attempt.handOff();
                try { handedOff.run(); } catch (RuntimeException notificationFailure) { net.methanium.veiled.Veiled.LOGGER.warn("LAN handoff notification failed", notificationFailure); }
                VeiledServerConnection.joinEndpoint(parent,expected.hostDisplayName(),attempt.endpoint());
            }));
    }
    public static void bind(Connection connection) {
        net.methanium.veiled.client.session.ClientRoomSession.bind(connection);
        GuestAttempt attempt=guest; if (attempt!=null) attempt.bind(connection);
    }
    public static void disconnected(Connection connection) { GuestAttempt attempt=guest; if (attempt!=null && attempt.owns(connection)) attempt.disconnected(connection); }
}
