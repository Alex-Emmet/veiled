package net.methanium.veiled.client.hosting;

import java.net.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.client.hosting.minecraft.Minecraft263HostingAdapter;
import net.methanium.veiled.hosting.*;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.hosting.lan.LanPublisher;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.hosting.relay.RelayHostAgent;
import net.methanium.veiled.hosting.relay.RelayReservation;
import net.methanium.veiled.server.hosting.*;
import net.methanium.veiled.voice.hosting.HostedVoiceEndpoints;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;

public final class HostController implements AutoCloseable {
    public enum State { INSTALLING, OPENING_WORLD, PREPARING, RUNNING, STOPPING, CLOSED, FAILED }
    private final MapRelease release;
    private final SharingMode sharing;
    private final AdmissionPolicy policy;
    private Screen parent;
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private final net.methanium.veiled.hosting.transport.OwnedResources preparation=new net.methanium.veiled.hosting.transport.OwnedResources();
    private volatile State state=State.INSTALLING;
    private volatile long downloaded;
    private String error;
    private HostedServerContext context;
    private Minecraft263HostingAdapter platform;
    private IntegratedServer server;
    private LanPublisher lan;
    private RelayHostAgent relay;
    private RelayReservation reservation;
    private int publishedPort;
    private record Prepared(HostedServerContext context,RelayReservation reservation,String warning) {}
    private static final class PreparationFailure extends RuntimeException {
        final String key;
        PreparationFailure(String key,Throwable cause) { super(key,cause); this.key=key; }
    }
    private boolean publishing;
    private long preparingAt;
    private boolean regenerating;
    private long regenerateAfter;
    public HostController(MapRelease release,SharingMode sharing,AdmissionPolicy policy,Screen parent) {
        this.release=release; this.sharing=sharing; this.policy=policy; this.parent=parent;
    }
    public State state() { return state; }
    public long downloaded() { return downloaded; }
    public MapRelease release() { return release; }
    public String error() { return error; }
    public HostedServerContext context() { return context; }
    public IntegratedServer server() { return server; }
    public boolean lanReady() { return lan!=null && server!=null && server.isPublished(); }
    public boolean relayReady() { return relay!=null && relay.available(); }
    public JoinCode code() { return relayReady()?relay.code():null; }
    public boolean locked() { return server!=null && HostedAdmissions.locked(server); }
    public boolean canRegenerate() { return relayReady() && !regenerating && System.nanoTime()>=regenerateAfter; }
    public boolean internetDisconnected() { return state==State.RUNNING && sharing!=SharingMode.LAN_ONLY && !relayReady(); }
    public void start() {
        UUID owner=Minecraft.getInstance().getUser().getProfileId();
        String ownerName=Minecraft.getInstance().getUser().getName();
        PrivateHosting.content().supply(() -> {
            String failureKey="hosting.veiled.install_failed";
            try {
                var expected=HostCompatibility.current(release.compatibility().requiredStemIds());
                if (!release.compatibility().equals(expected)) throw new PreparationFailure("hosting.veiled.incompatible",new IllegalStateException("Incompatible map release"));
                if (PrivateHosting.packages().installed().stream().noneMatch(value -> value.selection().equals(release.selection()))) {
                    if (PrivateHosting.configuration().catalogueBaseUri()==null) throw new IllegalStateException("Catalogue is not configured");
                    try (var catalogue=new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri());
                            var installer=new net.methanium.veiled.map.packageio.MapPackageInstaller(PrivateHosting.configuration().catalogueBaseUri(),PrivateHosting.packageRoot(),PrivateHosting.packages())) {
                        installer.install(catalogue.authenticate(release),expected,cancelled::get,value -> downloaded=value);
                    }
                }
                var lease=PrivateHosting.packages().acquire(release.selection(),expected);
                if (cancelled.get()) { lease.close(); throw new java.util.concurrent.CancellationException(); }
                RelayReservation reserved=null; String warning=null;
                failureKey="hosting.veiled.relay_failed";
                if (sharing!=SharingMode.LAN_ONLY) {
                    try { reserved=new RelayReservation(PrivateHosting.configuration(),ownerName,release.displayName(),release.selection().archiveSha256()); }
                    catch (Exception failure) {
                        if (sharing==SharingMode.INTERNET_ONLY) { lease.close(); throw failure; }
                        warning="hosting.veiled.relay_lan_running";
                    }
                }
                var session=reserved==null?new SessionKey(new HostedSessionId(UUID.randomUUID()),0):reserved.session();
                Path root=PrivateHosting.storageRoot(); Path profile=root.resolve("profiles").resolve(owner.toString()).resolve(release.selection().mapId());
                var paths=new VeiledStoragePaths(profile,root.resolve("editable/maps"),root.resolve("editable/worlds"),PrivateHosting.packageRoot(),
                    root.resolve("runtime").resolve(owner.toString()),profile.resolve("transactions"),profile.resolve("logs"));
                failureKey="hosting.veiled.approval_store_unreadable";
                try {
                    if (cancelled.get()) throw new java.util.concurrent.CancellationException();
                    var preparedContext=new HostedServerContext(session,owner,paths,sharing,policy,lease,ApprovedPlayersStore.load(profile));
                    preparation.own(() -> { if (!HostedServerContexts.bound(preparedContext)) lease.close(); });
                    if (reserved!=null) preparation.own(reserved);
                    return new Prepared(preparedContext,reserved,warning);
                }
                catch (Exception failure) { lease.close(); if (reserved!=null) reserved.close(); throw failure; }
            } catch (PreparationFailure failure) { throw failure; }
            catch (Exception failure) { throw new PreparationFailure(failureKey,failure); }
        }).whenComplete((prepared,failure) -> Minecraft.getInstance().execute(() -> {
            if (cancelled.get()) { if (prepared!=null) { prepared.context().source().close(); if (prepared.reservation()!=null) prepared.reservation().close(); } return; }
            if (failure!=null) {
                Throwable cause=failure;
                while (cause instanceof java.util.concurrent.CompletionException && cause.getCause()!=null) cause=cause.getCause();
                fail(cause instanceof PreparationFailure problem?problem.key:"hosting.veiled.start_failed",failure); return;
            }
            context=prepared.context(); reservation=prepared.reservation(); error=prepared.warning();
            platform=new Minecraft263HostingAdapter(context); state=State.OPENING_WORLD;
            var launchPlatform=platform;
            try { launchPlatform.start(parent).whenComplete((running,startFailure) -> Minecraft.getInstance().execute(() -> {
                if (cancelled.get()) { launchPlatform.cancel(); return; }
                if (startFailure!=null) { fail("hosting.veiled.start_failed",startFailure); return; }
                server=running; state=State.PREPARING; preparingAt=System.nanoTime();
            })); } catch (RuntimeException startFailure) { fail("hosting.veiled.start_failed",startFailure); }
        }));
    }
    public void tick() {
        if (platform!=null) platform.tick();
        if (cancelled.get()) return;
        Minecraft client=Minecraft.getInstance();
        if (server!=null && (client.getSingleplayerServer()!=server || HostedServerContexts.get(server)!=context)) { close(); return; }
        if (state==State.PREPARING && !publishing && HostedVoiceEndpoints.get(context.session())!=null) publish();
        if (state==State.PREPARING && !publishing && System.nanoTime()-preparingAt>java.time.Duration.ofSeconds(30).toNanos()) {
            fail("hosting.veiled.voice_unavailable",new IllegalStateException("The managed voice endpoint did not become ready")); return;
        }
        if (state==State.RUNNING && server!=null && (!server.isPublished() || server.getPort()!=publishedPort)) close();
        if (lan!=null) lan.snapshot(snapshot());
    }
    private SessionDescriptor snapshot() {
        return new SessionDescriptor(context.session(),Minecraft.getInstance().getUser().getName(),
            HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()),
            new JoinReadiness(true,true,true,true,true,relayReady(),relayReady()),release.displayName(),release.selection().archiveSha256(),
            !locked(),Instant.now().plusSeconds(6));
    }
    private void publish() {
        publishing=true;
        try {
            InetSocketAddress game=Minecraft263HostingAdapter.publish(server);
            publishedPort=game.getPort();
            if (sharing!=SharingMode.INTERNET_ONLY) lan=new LanPublisher(snapshot(),game.getPort());
            if (sharing==SharingMode.LAN_ONLY || reservation==null) running();
            else {
                var expectedContext=context; var expectedServer=server; var expectedReservation=reservation;
                var voice=HostedVoiceEndpoints.get(context.session());
                PrivateHosting.network().supply(() -> new RelayHostAgent(expectedContext,expectedServer,PrivateHosting.configuration(),game,voice,expectedReservation))
                .whenComplete((agent,failure) -> Minecraft.getInstance().execute(() -> {
                    if (cancelled.get()) { if (agent!=null) agent.close(); return; }
                    if (failure!=null) {
                        if (sharing==SharingMode.INTERNET_ONLY) { fail("hosting.veiled.relay_failed",failure); return; }
                        error="hosting.veiled.relay_lan_running";
                    } else relay=agent;
                    running();
                }));
            }
        } catch (Exception failure) { fail("hosting.veiled.publish_failed",failure); }
    }
    private void running() { state=State.RUNNING; parent=null; net.methanium.veiled.client.screen.RoomNavigation.openRoot(); }
    public void lock(boolean locked) {
        if (server==null) return;
        HostedAdmissions.locked(server,locked);
        if (relayReady()) {
            var agent=relay;
            PrivateHosting.network().run(() -> agent.accepting(!locked)).whenComplete((ignored,failure) -> Minecraft.getInstance().execute(() -> {
                if (!cancelled.get() && failure!=null) error="hosting.veiled.relay_failed";
            }));
        }
    }
    public void regenerate() {
        if (!canRegenerate()) return;
        regenerating=true;
        PrivateHosting.network().supply(relay::regenerate).whenComplete((next,failure) -> Minecraft.getInstance().execute(() -> {
            regenerating=false;
            if (cancelled.get()) return;
            if (failure==null) { error=null; return; }
            Throwable cause=failure;
            while (cause instanceof java.util.concurrent.CompletionException && cause.getCause()!=null) cause=cause.getCause();
            if (cause instanceof RelayRejectedException rejected) {
                regenerateAfter=System.nanoTime()+java.time.Duration.ofMillis(rejected.retryAfterMillis()).toNanos();
                error="hosting.veiled.relay."+rejected.code();
            } else error="hosting.veiled.relay_outcome_unknown";
        }));
    }
    private void fail(String key,Throwable failure) {
        Screen returnTo=parent; error=key; net.methanium.veiled.Veiled.LOGGER.error("Private hosting failed",failure);
        close(); state=State.FAILED;
        if (returnTo!=null && PrivateHosting.host()==this && Minecraft.getInstance().player==null) Minecraft.getInstance().gui.setScreen(returnTo);
    }
    @Override public void close() {
        if (!cancelled.compareAndSet(false,true)) return;
        state=State.STOPPING;
        RuntimeException aggregate=null;
        for (Runnable step : List.<Runnable>of(
                () -> { if (server!=null) HostedAdmissions.stop(server); },
                () -> { if (lan!=null) lan.close(); },
                () -> { if (relay!=null) relay.close(); },
                () -> { if (reservation!=null) reservation.close(); },
                () -> { if (platform!=null) platform.cancel(); else if (context!=null) context.source().close(); },
                preparation::close)) {
            try { step.run(); }
            catch (RuntimeException failure) { if (aggregate==null) aggregate=new IllegalStateException("Private host cleanup failed"); aggregate.addSuppressed(failure); }
        }
        lan=null; relay=null; reservation=null;
        server=null; context=null; platform=null; parent=null;
        state=State.CLOSED;
        if (aggregate!=null) net.methanium.veiled.Veiled.LOGGER.error("Private host cleanup failed",aggregate);
    }
}
