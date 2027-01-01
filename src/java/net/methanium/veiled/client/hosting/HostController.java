package net.methanium.veiled.client.hosting;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;
import net.methanium.veiled.hosting.protocol.relay.RelayRejectedException;
import net.methanium.veiled.hosting.protocol.session.HostedSessionId;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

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
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.infrastructure.voice.hosting.HostedVoiceEndpoints;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticStage;

public final class HostController implements AutoCloseable {
    public enum State { INSTALLING, OPENING_WORLD, PREPARING, RUNNING, STOPPING, CLOSED, FAILED }
    public enum CodeState { PREPARING, LAN_ONLY, CONFIRMED, UPDATING, CHECKING, UNCONFIRMED, UNAVAILABLE }
    public record InviteView(JoinCode code, CodeState codeState, boolean lanEnabled,
            boolean relayConnected, boolean locked, boolean mapListingUpdateFailed) {
        public boolean copyable() { return codeState==CodeState.CONFIRMED && code!=null; }
    }
    private volatile MapRelease release;
    private final HostLaunchRequest launch;
    private Screen parent;
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private final net.methanium.veiled.hosting.transport.OwnedResources preparation=new net.methanium.veiled.hosting.transport.OwnedResources();
    private volatile State state=State.INSTALLING;
    private volatile long downloaded;
    private String error;
    private boolean worldStarted;
    private HostedServerContext context;
    private Minecraft263HostingAdapter platform;
    private IntegratedServer server;
    private LanPublisher lan;
    private net.methanium.veiled.hosting.lan.RichLanPublisher richLan;
    private boolean richLanOpening;
    private long richLanRetryAt;
    private net.methanium.veiled.hosting.lan.VanillaLanAdvertiser vanillaLan;
    private long vanillaLanRetryAt;
    private RelayHostAgent relay;
    private int publishedPort;
    private enum InternetState { OFF, CONNECTING, CONNECTED, LOST }
    private InternetState internetState = InternetState.OFF;
    private boolean onlineWanted;
    private Boolean relayAccepting;
    private boolean updatingAccepting;
    private long acceptingRetryAt;
    private boolean changingAccess;
    private String accessError;
    private long sharingGeneration;
    private net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.CancellableSubmission<RelayHostAgent> recovery;
    private net.methanium.veiled.hosting.transport.OwnedResources recoveryResources;
    public boolean connectingOnline() { return internetState == InternetState.CONNECTING; }
    public boolean canReconnect() { return internetDisconnected() && !connectingOnline(); }
    public static final String MAP_UNUSABLE = "hosting.veiled.lobby.map_unusable";
    private static final class PreparationFailure extends RuntimeException {
        final String key;
        PreparationFailure(String key,Throwable cause) { super(key,cause); this.key=key; }
    }
    private boolean publishing;
    private long preparingAt;
    private boolean regenerating;
    private long regenerationDeadline;
    private boolean regenerationUnconfirmed;
    private long regenerateAfter;
    private net.methanium.veiled.client.session.ClientRoomSession.Token ownerToken;
    private net.methanium.veiled.client.diagnostics.ClientDiagnostics.WorkToken diagnosticWork;
    private ClientDiagnostics.WorkToken startupWork;
    public HostController(HostLaunchRequest launch,Screen parent) {
        this.launch=launch; this.release=launch.selectedRelease(); this.parent=parent;
    }
    public State state() { return state; }
    public long downloaded() { return downloaded; }
    public MapRelease release() { return release; }
    public String error() { return error; }
    /** True once the map was ready, so another map would not help. */
    public boolean worldStarted() { return worldStarted; }
    public HostedServerContext context() { return context; }
    public IntegratedServer server() { return server; }
    public HostedMapAdvertisement committedAdvertisement() {
        var client = Minecraft.getInstance();
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        if (room == null || room.mode() != net.methanium.veiled.network.view.setup.room.WaitingMode.PRIVATE_ROOM
                || state != State.RUNNING || !ownsCurrentClientSession() || server == null || context == null
                || client.player == null || client.getSingleplayerServer() != server
                || HostedServerContexts.get(server) != context || !client.player.getUUID().equals(context.owner())) return null;
        var manager = net.methanium.veiled.server.ServerRuntime.find(server);
        var advertisement = context.advertisement().get();
        return manager != null && room.roomEpoch().equals(manager.roomEpoch()) && advertisement != null
                && room.roomEpoch().equals(advertisement.roomEpoch())
                && room.selectionRevision() == advertisement.selectionRevision() ? advertisement : null;
    }

    public boolean lanReady() { return lan!=null && server!=null && server.isPublished(); }
    public net.methanium.veiled.hosting.relay.RelayControl.OperationHealth relayOperationHealth() {
        var agent = relay;
        return agent == null ? net.methanium.veiled.hosting.relay.RelayControl.OperationHealth.HEALTHY : agent.operationHealth();
    }
    public boolean relayControlsAvailable() {
        return !relayReady() || relayOperationHealth() == net.methanium.veiled.hosting.relay.RelayControl.OperationHealth.HEALTHY;
    }
    public boolean relayReady() { return relay!=null && relay.available(); }
    public boolean ownsCurrentClientSession() { return net.methanium.veiled.client.session.ClientRoomSession.ownsAttempt(ownerToken,this); }
    public JoinCode code() { return inviteView().code(); }
    public InviteView inviteView() {
        var agent=relay;
        boolean connected=agent!=null && agent.available();
        if (connected && regenerating && System.nanoTime() - regenerationDeadline >= 0)
            return new InviteView(null, CodeState.CHECKING, lanReady(), true, locked(), agent.advertisementFailed());
        return inviteView(state,onlineWanted,connectingOnline(),connected,connected?agent.code():null,regenerating,
            regenerationUnconfirmed,lanReady(),locked(),connected && agent.advertisementFailed());
    }
    static InviteView inviteView(State state,boolean online,boolean connecting,boolean connected,JoinCode candidate,
            boolean regenerating,boolean unconfirmed,boolean lanEnabled,boolean locked,boolean mapFailed) {
        CodeState status;
        if (state==State.INSTALLING || state==State.OPENING_WORLD || state==State.PREPARING) status=CodeState.PREPARING;
        else if (state!=State.RUNNING) status=CodeState.UNAVAILABLE;
        else if (!online) status=CodeState.LAN_ONLY;
        else if (connecting) status=CodeState.PREPARING;
        else if (!connected) status=CodeState.UNAVAILABLE;
        else if (regenerating) status=CodeState.UPDATING;
        else if (unconfirmed) status=CodeState.UNCONFIRMED;
        else status=candidate==null?CodeState.PREPARING:CodeState.CONFIRMED;
        return new InviteView(status==CodeState.CONFIRMED?candidate:null,status,lanEnabled,connected,locked,mapFailed);
    }
    public boolean locked() { return server!=null && HostedAdmissions.locked(server); }
    public boolean canRegenerate() { return relayReady() && relayControlsAvailable() && !regenerating && System.nanoTime()>=regenerateAfter; }
    public boolean internetDisconnected() { return state==State.RUNNING && onlineWanted && !relayReady(); }
    public void start() {
        ownerToken=net.methanium.veiled.client.session.ClientRoomSession.begin(this);
        startupWork=ClientDiagnostics.beginWork();
        diagnosticWork=ClientDiagnostics.beginWork(startupWork);
        UUID owner=Minecraft.getInstance().getUser().getProfileId();
        PrivateHosting.content().supply(() -> {
            String failureKey="hosting.veiled.install_failed";
            try {
                Path root=PrivateHosting.storageRoot();
                var profiles=new RoomProfileRepository(root.resolve("profiles").resolve(owner.toString()));
                var profileEntry=profiles.find(launch.profileId()).orElse(null);
                if (profileEntry==null) {
                    if (launch.mode()==HostLaunchRequest.LaunchMode.RESUME_PROFILE) throw new IllegalStateException("Saved room profile is missing");
                    profileEntry=profiles.create(launch.profileId(),release.displayName());
                }
                Path profile=profiles.path(profileEntry);
                var profileLease=profiles.acquire(profileEntry);
                preparation.own(() -> { if (context==null || !HostedServerContexts.bound(context)) profileLease.close(); });
                var roomStore=new HostedRoomStateStore(profile.resolve("room.json"));
                boolean resume = launch.mode()==HostLaunchRequest.LaunchMode.RESUME_PROFILE;
                HostedRoomStateStore.Snapshot saved=null;
                boolean damagedRoom=false;
                try { if (roomStore.exists()) saved=roomStore.load(); }
                catch (java.io.IOException damaged) {
                    if (resume) throw new PreparationFailure(MAP_UNUSABLE,damaged);
                    damagedRoom=true;
                }
                if (resume) {
                    var installed = saved==null || saved.selection()==null ? null : PrivateHosting.packages().installed(saved.selection());
                    if (installed == null || !installed.releaseId().equals(saved.releaseId()))
                        throw new PreparationFailure(MAP_UNUSABLE,new IllegalStateException("Exact saved release is unavailable"));
                    release = installed;
                }
                var expected=HostCompatibility.current(release.compatibility().requiredStemIds());
                if (!release.compatibility().canLoadOn(expected)) throw new PreparationFailure(resume?MAP_UNUSABLE:"hosting.veiled.incompatible",new IllegalStateException("Incompatible map release"));
                if (PrivateHosting.packages().installed(release.selection()) == null) {
                    if (PrivateHosting.configuration().catalogueBaseUri()==null) throw new IllegalStateException("Catalogue is not configured");
                    try (var installer=new net.methanium.veiled.map.packageio.MapPackageInstaller(PrivateHosting.configuration().catalogueBaseUri(),PrivateHosting.packageRoot(),PrivateHosting.packages())) {
                        preparation.own(installer);
                        installer.install(release,expected,cancelled::get,value -> downloaded=value);
                    }
                }
                InstalledPackageRegistry.Lease lease;
                try { lease=PrivateHosting.packages().acquire(release.selection(),expected); }
                catch (java.io.IOException damaged) { throw new PreparationFailure(resume?MAP_UNUSABLE:"hosting.veiled.install_failed",damaged); }
                if (cancelled.get()) { lease.close(); throw new java.util.concurrent.CancellationException(); }
                var session=new SessionKey(new HostedSessionId(UUID.randomUUID()),0);
                var paths=new VeiledStoragePaths(profile,root.resolve("editable/maps"),root.resolve("editable/worlds"),PrivateHosting.packageRoot(),
                    root.resolve("runtime").resolve(owner.toString()),profile.resolve("transactions"),profile.resolve("logs"));
                failureKey="hosting.veiled.approval_store_unreadable";
                try {
                    var approved=ApprovedPlayersStore.load(profile);
                    failureKey="hosting.veiled.start_failed";
                    profiles.recordLobby(profileEntry.id());
                    // Only now, because an unrecorded lobby is found again by its room.json.
                    if (damagedRoom) Files.move(profile.resolve("room.json"),profile.resolve("room.json.damaged-"+System.currentTimeMillis()),StandardCopyOption.ATOMIC_MOVE);
                    var preparedContext=new HostedServerContext(session,owner,paths,
                        new java.util.concurrent.atomic.AtomicReference<>(new HostedAccess(0,GuestAccessStore.load(profile),true)),
                        PrivateHosting.configuration().admissions(),lease,approved,
                        launch,saved==null?null:saved.commitId(),profileLease,new java.util.concurrent.atomic.AtomicReference<>());
                    preparation.own(() -> { if (!HostedServerContexts.bound(preparedContext)) releaseUnboundPackage(preparedContext); });
                    return preparedContext;
                }
                catch (Exception failure) { lease.close(); throw failure; }
            } catch (PreparationFailure failure) { throw failure; }
            catch (Exception failure) { throw new PreparationFailure(failureKey,failure); }
        }).whenComplete((prepared,failure) -> {
            Throwable terminalCause=WorkOutcome.unwrap(failure);
            if(terminalCause instanceof PreparationFailure && terminalCause.getCause()!=null)terminalCause=WorkOutcome.unwrap(terminalCause.getCause());
            ClientDiagnostics.completeWork(DiagnosticStage.HOST_PREPARATION,diagnosticWork,downloaded,
                WorkOutcome.of(terminalCause),DiagnosticFailurePoint.HOST_PREPARATION,terminalCause);
            Minecraft.getInstance().execute(() -> {
            if (cancelled.get()) { if (prepared!=null) releaseUnboundPackage(prepared); return; }
            if (failure!=null) {
                Throwable cause=failure;
                while (cause instanceof java.util.concurrent.CompletionException && cause.getCause()!=null) cause=cause.getCause();
                fail(cause instanceof PreparationFailure problem?problem.key:"hosting.veiled.start_failed",failure); return;
            }
            context=prepared;
            platform=new Minecraft263HostingAdapter(context); state=State.OPENING_WORLD; worldStarted=true;
            var launchPlatform=platform;
            try { launchPlatform.start(parent).whenComplete((running,startFailure) -> Minecraft.getInstance().execute(() -> {
                if (cancelled.get()) { launchPlatform.cancel(); return; }
                if (startFailure!=null) { fail("hosting.veiled.start_failed",startFailure); return; }
                server=running; state=State.PREPARING; preparingAt=System.nanoTime();
            })); } catch (RuntimeException startFailure) { fail("hosting.veiled.start_failed",startFailure); }
            });
        });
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
        if (state==State.RUNNING) reconcileSharing();
        if (lan!=null) {
            var manager = net.methanium.veiled.server.ServerRuntime.find(server);
            var listing = manager == null ? null : manager.lanListing();
            if (richLan != null) richLan.snapshot(listing);
            if (listing != null && richLan == null && !richLanOpening && System.nanoTime() - richLanRetryAt >= 0) {
                richLanOpening = true;
                var expectedServer = server;
                int port = publishedPort;
                PrivateHosting.network().supply(() -> new net.methanium.veiled.hosting.lan.RichLanPublisher(listing, port))
                    .whenComplete((opened, failure) -> {
                        try { Minecraft.getInstance().execute(() -> {
                        richLanOpening = false;
                        if (cancelled.get() || server != expectedServer || lan == null) { if (opened != null) opened.close(); return; }
                        if (failure != null) richLanRetryAt = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
                        else richLan = opened;
                        }); } catch (java.util.concurrent.RejectedExecutionException stopped) { if (opened != null) opened.close(); }
                    });
            }
            var descriptor = snapshot();
            lan.snapshot(descriptor);
            if (vanillaLan == null && System.nanoTime() >= vanillaLanRetryAt) startVanillaLan();
            if (vanillaLan != null) vanillaLan.update(net.methanium.veiled.hosting.lan.VanillaLanAnnouncementCodec.Kind.MANAGED_ROOM,
                descriptor.hostDisplayName(), publishedPort, descriptor.acceptingPlayers()
                    && descriptor.readiness().readyFor(net.methanium.veiled.hosting.protocol.admission.JoinRoute.DIRECT_LAN));
        }
        if (relay!=null && context.advertisement().get()!=null) relay.advertise(context.advertisement().get());
    }
    private SessionDescriptor snapshot() {
        var committed=Objects.requireNonNull(context.advertisement().get(),"No committed map to advertise");
        return new SessionDescriptor(context.session(),Minecraft.getInstance().getUser().getName(),
            HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()),
            new JoinReadiness(true,true,true,true,true,relayReady(),relayReady()),committed.displayName(),committed.selection().archiveSha256(),
            !locked(),Instant.now().plusSeconds(6));
    }
    private void startVanillaLan() {
        try { vanillaLan = new net.methanium.veiled.hosting.lan.VanillaLanAdvertiser(null); }
        catch (java.io.IOException | RuntimeException failure) {
            vanillaLanRetryAt = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            net.methanium.veiled.Veiled.LOGGER.warn("Minecraft LAN announcements are unavailable; Veiled discovery remains active", failure);
        }
    }
    private void publish() {
        publishing=true;
        try {
            InetSocketAddress game=Minecraft263HostingAdapter.publish(server);
            publishedPort=game.getPort();
            lan=new LanPublisher(snapshot(),game.getPort());
            startVanillaLan();
            running();
        } catch (Exception failure) { fail("hosting.veiled.publish_failed",failure); }
    }
    private void reconcileSharing() {
        boolean online = context.access().get().settings().online() && PrivateHosting.configuration().relayConfigured();
        if (online != onlineWanted) {
            onlineWanted = online;
            if (online) connectSharing();
            else disconnectSharing();
        }

        var agent = relay;
        boolean accepting = !locked();
        if (agent == null || !agent.available() || updatingAccepting || !relayControlsAvailable()
                || Objects.equals(relayAccepting, accepting) || System.nanoTime() - acceptingRetryAt < 0) return;
        updatingAccepting = true;
        PrivateHosting.network().run(() -> agent.accepting(accepting)).whenComplete((ignored, failure) -> Minecraft.getInstance().execute(() -> {
            if (relay != agent) return;
            updatingAccepting = false;
            if (failure == null) relayAccepting = accepting;
            else acceptingRetryAt = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        }));
    }
    public void reconnectInternetSharing() {
        if (canReconnect()) connectSharing();
    }
    private boolean currentSharing(long generation, HostedServerContext expectedContext, IntegratedServer expectedServer) {
        return !cancelled.get() && sharingGeneration == generation && context == expectedContext && server == expectedServer
            && state == State.RUNNING && ownsCurrentClientSession()
            && Minecraft.getInstance().getSingleplayerServer() == expectedServer && HostedServerContexts.get(expectedServer) == expectedContext;
    }
    private static java.util.concurrent.CompletableFuture<Void> onServer(IntegratedServer server, Runnable operation) {
        var result = new java.util.concurrent.CompletableFuture<Void>();
        server.execute(() -> {
            try { operation.run(); result.complete(null); }
            catch (Throwable failure) { result.completeExceptionally(failure); }
        });
        return result;
    }
    /** Ends the current relay association. LAN guests and approval decisions stay. */
    private java.util.concurrent.CompletableFuture<Void> retireSharing(InternetState next) {
        sharingGeneration++;
        if (recovery != null) recovery.cancel();
        var oldResources = recoveryResources;
        recovery = null; recoveryResources = null;
        internetState = next;
        regenerating = false; regenerationUnconfirmed = false;
        relayAccepting = null; updatingAccepting = false;
        var expectedContext = context; var expectedServer = server;
        var oldAgent = relay; relay = null;
        if (oldAgent == null && oldResources != null) oldResources.close();
        var revoked = onServer(expectedServer, () -> {
            var old = RelayBindings.get(expectedServer);
            if (old != null) RelayBindings.revoke(expectedServer, expectedContext, old.epoch());
        });
        // Online guests first read why they were disconnected.
        return oldAgent == null ? revoked : revoked.whenCompleteAsync((ignored, failure) -> {
            oldAgent.close();
            if (oldResources != null) oldResources.close();
        }, java.util.concurrent.CompletableFuture.delayedExecutor(750, java.util.concurrent.TimeUnit.MILLISECONDS));
    }
    private void disconnectSharing() {
        error = null;
        retireSharing(InternetState.OFF).exceptionally(failure -> {
            net.methanium.veiled.Veiled.LOGGER.warn("Internet sharing did not stop cleanly", failure);
            return null;
        });
    }
    private void connectSharing() {
        var retired = retireSharing(InternetState.CONNECTING);
        long generation = sharingGeneration;
        var resources = new net.methanium.veiled.hosting.transport.OwnedResources();
        recoveryResources = resources;
        var expectedContext = context; var expectedServer = server;
        var voice = HostedVoiceEndpoints.get(expectedContext.session());
        var game = new InetSocketAddress(InetAddress.getLoopbackAddress(), publishedPort);
        String ownerName = Minecraft.getInstance().getUser().getName();
        var config = PrivateHosting.configuration();
        retired.whenComplete((ignored, revocationFailure) -> Minecraft.getInstance().execute(() -> {
            if (!currentSharing(generation, expectedContext, expectedServer)) { resources.close(); return; }
            if (revocationFailure != null) { sharingFailed(generation, resources, revocationFailure); return; }
            recovery = PrivateHosting.network().submitCancellable(() -> {
                var advertisement = Objects.requireNonNull(expectedContext.advertisement().get());
                var reserved = resources.own(new RelayReservation(config, ownerName,
                    advertisement.displayName(), advertisement.selection().archiveSha256(), resources));
                var response = reserved.control().request(net.methanium.veiled.hosting.protocol.relay.RelayMessages.LOCK,
                    net.methanium.veiled.hosting.protocol.relay.RelayMessages.LOCKED, out -> {
                        HostingProtocol.session(out, reserved.session()); out.writeBoolean(false);
                    });
                try (var in = response.input()) { if (in.readBoolean()) throw new java.io.IOException("Candidate relay is accepting players"); HostingProtocol.end(in); }
                return resources.own(new RelayHostAgent(expectedContext, expectedServer, config, game, voice, reserved,
                    new RelayEpoch(generation, reserved.session())));
            }, resources::close);
            recovery.completion().thenCompose(agent -> onServer(expectedServer, () -> {
                if (resources.closed() || HostedServerContexts.get(expectedServer) != expectedContext
                        || !expectedServer.isPublished() || expectedServer.getPort() != publishedPort
                        || voice == null || HostedVoiceEndpoints.get(expectedContext.session()) != voice)
                    throw new IllegalStateException("Hosting endpoints changed");
                RelayBindings.install(expectedServer, expectedContext, agent.epoch());
            }).thenCompose(nothing -> PrivateHosting.network().supply(() -> {
                if (resources.closed() || HostedVoiceEndpoints.get(expectedContext.session()) != voice)
                    throw new IllegalStateException("Hosting voice endpoint changed");
                agent.activate(Objects.requireNonNull(expectedContext.advertisement().get()));
                agent.accepting(!HostedAdmissions.locked(expectedServer));
                return agent;
            }))).whenComplete((agent, failure) -> Minecraft.getInstance().execute(() -> {
                if (!currentSharing(generation, expectedContext, expectedServer)) { resources.close(); return; }
                if (failure != null || agent == null || !agent.available() || !expectedServer.isPublished()
                        || expectedServer.getPort() != publishedPort || HostedVoiceEndpoints.get(expectedContext.session()) != voice) {
                    sharingFailed(generation, resources, failure == null ? new IllegalStateException("Relay readiness lost") : failure); return;
                }
                relay = agent; recovery = null; internetState = InternetState.CONNECTED; error = null;
            }));
        }));
    }
    private void sharingFailed(long generation, net.methanium.veiled.hosting.transport.OwnedResources resources, Throwable failure) {
        resources.close();
        if (sharingGeneration != generation || cancelled.get()) return;
        recovery = null; internetState = InternetState.LOST;
        error = "hosting.veiled.relay_lan_running";
        net.methanium.veiled.Veiled.LOGGER.warn("Internet sharing unavailable; hosted world retained", failure);
    }

    private void running() {
        if (cancelled.get() || !net.methanium.veiled.client.session.ClientRoomSession.ownsAttempt(ownerToken,this)) return;
        state=State.RUNNING;
        ClientDiagnostics.completeWork(DiagnosticStage.HOST_START,startupWork,1,WorkOutcome.COMPLETED,null,null);
        parent=null;
        net.methanium.veiled.client.screen.setup.room.RoomNavigation.reconcile(net.methanium.veiled.debug.client.NavigationReason.HOST_START_COMPLETED);
    }
    public boolean changingAccess() { return changingAccess; }
    public void changeAccess(GuestAccess settings, boolean locked) {
        if (server == null || context == null || changingAccess) return;
        var expectedServer = server;
        changingAccess = true;
        HostedAdmissions.changeAccess(expectedServer, context.access().get().revision(), settings, locked)
            .whenComplete((result, failure) -> Minecraft.getInstance().execute(() -> {
                changingAccess = false;
                if (server != expectedServer) return;
                accessError = failure != null || result == null ? "hosting.veiled.access.forbidden" : switch (result) {
                    case APPLIED -> null;
                    case NOT_SAVED -> "hosting.veiled.access.not_saved";
                    case CONFLICT -> "hosting.veiled.access.conflict";
                    case FORBIDDEN -> "hosting.veiled.access.forbidden";
                };
            }));
    }
    public String accessError() { return accessError; }
    public void regenerate() {
        if (!canRegenerate()) return;
        var agent=relay;
        boolean wasUnconfirmed=regenerationUnconfirmed;
        regenerating=true;
        regenerationDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(12);
        try {
            agent.regenerateAsync().whenComplete((next, failure) -> Minecraft.getInstance().execute(() -> {
                if (relay == agent) finishRegeneration(wasUnconfirmed, failure);
            }));
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            finishRegeneration(wasUnconfirmed, closed);
        }
    }
    void finishRegeneration(boolean wasUnconfirmed,Throwable failure) {
        regenerating=false;
        if (cancelled.get()) return;
        if (failure==null) { regenerationUnconfirmed=false; error=null; return; }
        Throwable cause=failure;
        while (cause instanceof java.util.concurrent.CompletionException && cause.getCause()!=null) cause=cause.getCause();
        regenerationUnconfirmed=wasUnconfirmed || !(cause instanceof RelayRejectedException);
        if (cause instanceof RelayRejectedException rejected) {
            regenerateAfter=System.nanoTime()+java.time.Duration.ofMillis(rejected.retryAfterMillis()).toNanos();
            error="hosting.veiled.relay."+rejected.code();
        } else error="hosting.veiled.relay_outcome_unknown";
    }
    private void fail(String key,Throwable failure) {
        ClientDiagnostics.completeWork(DiagnosticStage.HOST_START,startupWork,1,WorkOutcome.of(failure),
            DiagnosticFailurePoint.HOST_PREPARATION,state==State.INSTALLING?null:failure);
        for(Throwable cause=failure;cause!=null;cause=cause.getCause())
            if(cause instanceof HostedBootstrapResolver.IntentMismatchException) {
                net.methanium.veiled.client.diagnostics.ClientDiagnostics.signal(net.methanium.veiled.debug.client.DiagnosticSignal.MAP_INTENT_MISMATCH,diagnosticWork);
                break;
            }
        Screen returnTo=parent; error=key; net.methanium.veiled.Veiled.LOGGER.error("Private hosting failed",failure);
        close(); state=State.FAILED;
        if (returnTo!=null && PrivateHosting.host()==this && Minecraft.getInstance().player==null) Minecraft.getInstance().gui.setScreen(returnTo);
    }
    private static void releaseUnboundPackage(HostedServerContext context) {
        context.source().requestRelease().whenComplete((ignored, failure) -> {
            if (failure != null) net.methanium.veiled.Veiled.LOGGER.warn("Could not release the unbound host package", failure);
        });
    }

    @Override public void close() {
        if (!cancelled.compareAndSet(false,true)) return;
        ClientDiagnostics.completeWork(DiagnosticStage.HOST_START,startupWork,1,WorkOutcome.CANCELLED,null,null);
        if(net.methanium.veiled.client.session.ClientRoomSession.ownsAttempt(ownerToken,this))
            net.methanium.veiled.client.session.ClientRoomSession.beginClosing(ownerToken);
        sharingGeneration++;
        if (recovery != null) recovery.cancel();
        if (recoveryResources != null) recoveryResources.close();
        state=State.STOPPING;
        RuntimeException aggregate=null;
        for (Runnable step : List.<Runnable>of(
                () -> { if (server!=null) HostedAdmissions.stop(server); },
                () -> { if (lan!=null) lan.close(); },
                () -> { if (richLan!=null) richLan.close(); },
                () -> { if (vanillaLan!=null) vanillaLan.close(); },
                () -> { if (relay!=null) relay.close(); },
                () -> { if (platform!=null) platform.cancel(); else if (context!=null) releaseUnboundPackage(context); },
                preparation::close)) {
            try { step.run(); }
            catch (RuntimeException failure) { if (aggregate==null) aggregate=new IllegalStateException("Private host cleanup failed"); aggregate.addSuppressed(failure); }
        }
        lan=null; richLan=null; vanillaLan=null; relay=null;
        server=null; context=null; platform=null; parent=null;
        state=State.CLOSED;
        if (aggregate!=null) net.methanium.veiled.Veiled.LOGGER.error("Private host cleanup failed",aggregate);
    }
}
