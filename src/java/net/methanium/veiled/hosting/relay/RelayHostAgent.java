package net.methanium.veiled.hosting.relay;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.PeerStage;
import net.methanium.veiled.hosting.protocol.admission.SecretToken;
import net.methanium.veiled.hosting.protocol.admission.TicketPurpose;
import net.methanium.veiled.hosting.protocol.relay.RelayFrame;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;
import net.methanium.veiled.hosting.protocol.relay.RelayRejectedException;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.voice.VoiceGrant;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.hosting.HostingConfiguration;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.hosting.transport.*;
import net.methanium.veiled.server.hosting.*;
import net.minecraft.server.MinecraftServer;
import static net.methanium.veiled.hosting.protocol.relay.RelayMessages.*;

public final class RelayHostAgent implements AutoCloseable {
    private final HostedServerContext context;
    private final RelayEpoch epoch;
    private volatile boolean activated;
    public RelayEpoch epoch() { return epoch; }
    private final MinecraftServer server;
    private final HostingConfiguration config;
    private final InetSocketAddress game,svc,relayVoice;
    private final RelayControl control;
    private final RelayReservation reservation;
    private final ExecutorService workers=Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService deadlines=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-Host-Deadlines").factory());
    private final Map<PeerId,Resources> peers=new ConcurrentHashMap<>();
    private final AtomicBoolean closed=new AtomicBoolean();
    private volatile JoinCode code;
    private UUID regeneration;
    private final java.util.concurrent.atomic.AtomicReference<Boolean> desiredAccepting = new java.util.concurrent.atomic.AtomicReference<>();
    private final AtomicBoolean updatingLock = new AtomicBoolean();
    public RelayControl.OperationHealth operationHealth() { return control.operationHealth(); }
    private final java.util.concurrent.atomic.AtomicReference<HostedMapAdvertisement> pendingMap=new java.util.concurrent.atomic.AtomicReference<>();
    private final AtomicBoolean advertising=new AtomicBoolean();
    private volatile long advertisedRevision=-1,mapRetry;
    private volatile boolean advertisementFailed;
    public boolean advertisementFailed(){return advertisementFailed;}
    public void advertise(HostedMapAdvertisement advertisement) {
        if(!available() || advertisement.selectionRevision()<=advertisedRevision)return;
        pendingMap.accumulateAndGet(advertisement,(old,next) -> old==null || next.selectionRevision()>old.selectionRevision()?next:old);
        if(System.nanoTime()<mapRetry || !advertising.compareAndSet(false,true))return;
        workers.execute(() -> {
            try {
                var latest=pendingMap.get();
                control.requestAndApply(UUID.randomUUID(), UPDATE_ROOM_MAP, ROOM_MAP_UPDATED, out -> {
                    HostingProtocol.session(out,epoch.remoteSession());out.writeLong(latest.selectionRevision());
                    HostingProtocol.text(out,latest.displayName(),128);HostingProtocol.text(out,latest.selection().archiveSha256(),64);
                }, response -> {
                    try (var in = response.input()) {
                        long revision = in.readLong();
                        HostingProtocol.end(in);
                        requireCurrent();
                        advertisedRevision = revision;
                        advertisementFailed = false;
                    }
                    return null;
                });
            } catch(IOException | InterruptedException failure) {
                mapRetry=System.nanoTime()+java.time.Duration.ofSeconds(5).toNanos();
                advertisementFailed=true;
                if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
            } finally {advertising.set(false);}
        });
    }
    private final class Resources implements AutoCloseable {
        volatile java.net.Socket backend,data;
        volatile AutoCloseable binding;
        volatile PeerVoiceEndpoint voice;
        volatile SocketPipe pipe;
        final OwnedResources resources=new OwnedResources();
        final AtomicBoolean ended=new AtomicBoolean();
        @Override public void close() {
            if (!ended.compareAndSet(false,true)) return;
            try { resources.close(); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Private peer cleanup failed",failure); }
        }
    }
    public RelayHostAgent(HostedServerContext context,MinecraftServer server,HostingConfiguration config,InetSocketAddress game,
            InetSocketAddress svc,RelayReservation reservation, RelayEpoch epoch) throws IOException,InterruptedException {
        if (context.admissionLimits().activeExternalConnections() > reservation.peerCapacity())
            throw new IOException("Relay capacity is smaller than the hosted room capacity");
        this.epoch=epoch;
        this.context=context; this.server=server; this.config=config; this.game=game; this.svc=svc;
        this.reservation=reservation;
        relayVoice=new InetSocketAddress(config.relayHost(),config.relayVoicePort());
        control=reservation.control();
        reservation.handlers(frame -> workers.execute(() -> open(frame)),this::close);
        if (!reservation.session().equals(epoch.remoteSession()) || reservation.closed()) {
            close(); throw new IOException("Relay reservation expired");
        }
    }
    public void activate(HostedMapAdvertisement advertisement) throws IOException, InterruptedException {
        requireCurrent();
        var updated = control.request(UPDATE_ROOM_MAP, ROOM_MAP_UPDATED, out -> {
            HostingProtocol.session(out, epoch.remoteSession()); out.writeLong(advertisement.selectionRevision());
            HostingProtocol.text(out, advertisement.displayName(), 128);
            HostingProtocol.text(out, advertisement.selection().archiveSha256(), 64);
        });
        try (var in = updated.input()) { advertisedRevision = in.readLong(); HostingProtocol.end(in); }
        requireCurrent();
        var response = control.request(CREATE, CREATED, out -> HostingProtocol.session(out, epoch.remoteSession()));
        try (var in = response.input()) {
            if (!HostingProtocol.session(in).equals(epoch.remoteSession())) throw new IOException("Relay session mismatch");
            code = JoinCode.parse(HostingProtocol.text(in, 4)); HostingProtocol.end(in);
        }
        requireCurrent(); activated = true;
    }
    private void requireCurrent() throws IOException {
        if (closed.get() || !RelayBindings.current(server, context, epoch) || !endpointsReady())
            throw new IOException("Obsolete relay epoch or unavailable hosting endpoints");
    }
    private boolean endpointsReady() {
        return svc != null && server.isPublished() && server.getPort() == game.getPort()
            && net.methanium.veiled.infrastructure.voice.hosting.HostedVoiceEndpoints.get(context.session()) == svc;
    }
    public JoinCode code() { return code; }
    public boolean available() { return activated && !closed.get() && !control.isClosed() && endpointsReady() && RelayBindings.current(server, context, epoch); }
    public CompletableFuture<JoinCode> regenerateAsync() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return regenerate();
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new CompletionException(failure);
            } catch (IOException failure) {
                throw new CompletionException(failure);
            }
        }, workers);
    }

    private synchronized JoinCode regenerate() throws IOException,InterruptedException {
        requireCurrent();
        if (regeneration==null) regeneration=UUID.randomUUID();
        try {
            return control.requestAndApply(regeneration, REGENERATE, CODE,
                out -> HostingProtocol.session(out, epoch.remoteSession()), reply -> {
                    var in = reply.input();
                    var next = JoinCode.parse(HostingProtocol.text(in, 4));
                    HostingProtocol.end(in);
                    requireCurrent();
                    code = next;
                    regeneration = null;
                    publishCode();
                    return next;
                });
        } catch (RelayRejectedException rejected) { regeneration=null; throw rejected; }
    }
    public void accepting(boolean accepting) throws IOException, InterruptedException {
        requireCurrent();
        desiredAccepting.set(accepting);
        while (desiredAccepting.get() != null && updatingLock.compareAndSet(false, true)) {
            try {
                Boolean desired = desiredAccepting.getAndSet(null);
                if (desired == null) continue;
                control.requestAndApply(UUID.randomUUID(), LOCK, LOCKED, out -> {
                    HostingProtocol.session(out, epoch.remoteSession());
                    out.writeBoolean(desired);
                }, response -> {
                    var in = response.input();
                    if (in.readBoolean() != desired) throw new IOException("Relay lock state mismatch");
                    HostingProtocol.end(in);
                    requireCurrent();
                    publishCode();
                    return null;
                });
            } finally {
                updatingLock.set(false);
            }
        }
    }

    private void publishCode() {
        var confirmed = code;
        server.execute(() -> { if (available()) RelayBindings.confirmCode(server, context, epoch, confirmed); });
    }
    private void state(PeerId peer,PeerStage stage) {
        try { control.send(PEER_STATE,out -> { HostingProtocol.session(out,epoch.remoteSession()); HostingProtocol.uuid(out,peer.value()); out.writeByte(stage.ordinal()); }); }
        catch (IOException failure) { close(); }
        if (stage==PeerStage.CLOSED) { Resources owned=peers.remove(peer); if (owned!=null) owned.close(); }
    }
    private void open(RelayFrame frame) {
        Resources owned=new Resources(); PeerId peer=null;
        if (!available()) { owned.close(); return; }
        try {
            var in=frame.input(); if (!HostingProtocol.session(in).equals(epoch.remoteSession())) throw new IOException("Relay generation mismatch");
            peer=new PeerId(HostingProtocol.uuid(in)); SecretToken ticket=new SecretToken(HostingProtocol.text(in,43)); var grant=VoiceGrant.read(in); HostingProtocol.end(in);
            if (!grant.session().equals(epoch.remoteSession()) || !grant.peer().equals(peer) || closed.get()
                    || peers.size() >= reservation.peerCapacity() || peers.putIfAbsent(peer, owned) != null)
                throw new IOException("Host peer capacity reached");
            PeerId boundPeer=peer;
            owned.backend=owned.resources.own(new java.net.Socket()); owned.backend.connect(game,10_000);
            owned.binding=owned.resources.own(PeerBindingRegistry.register(server,owned.backend.getLocalSocketAddress(),epoch,peer,stage -> state(boundPeer,stage)));
            owned.voice=owned.resources.own(new PeerVoiceEndpoint(grant,relayVoice,svc));
            owned.data=TcpClient.connect(config.relayHost(),config.relayDataPort(),config.relayTls(),owned.resources);
            HostingProtocol.writeFrame(owned.data.getOutputStream(),ATTACH,HostingProtocol.encode(out -> {
                out.writeByte(TicketPurpose.HOST_GAME_ATTACH.ordinal()); HostingProtocol.text(out,ticket.wireValue(),43);
            }));
            var ready=HostingProtocol.readFrame(owned.data.getInputStream());
            if (ready.kind()!=STREAM_READY) throw new IOException("Relay data pairing failed"); HostingProtocol.end(ready.input());
            if (!available() || owned.ended.get() || HostedServerContexts.get(server)!=context) throw new IOException("Obsolete host attachment");
            owned.pipe=owned.resources.own(new SocketPipe(owned.backend,owned.data,() -> state(boundPeer,PeerStage.CLOSED),deadlines,workers,
                net.methanium.veiled.telemetry.HostingTelemetry.metrics(net.methanium.veiled.telemetry.HostingTelemetry.Component.HOST_PIPE))); owned.pipe.start();
        } catch (Exception failure) {
            owned.close(); if (peer!=null) { peers.remove(peer,owned); state(peer,PeerStage.CLOSED); }
        }
    }
    @Override public void close() {
        if (!closed.compareAndSet(false,true)) return;
        activated=false;
        server.execute(() -> RelayBindings.revoke(server, context, epoch));
        if (reservation!=null) reservation.close(); peers.values().forEach(Resources::close); peers.clear(); deadlines.shutdownNow(); workers.shutdownNow();
    }
}
