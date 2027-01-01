package net.methanium.veiled.client.hosting;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.JoinRoute;
import net.methanium.veiled.hosting.protocol.admission.SecretToken;
import net.methanium.veiled.hosting.protocol.admission.TicketPurpose;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;
import net.methanium.veiled.hosting.protocol.session.AttemptId;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.methanium.veiled.hosting.protocol.session.SessionKey;
import net.methanium.veiled.hosting.protocol.voice.VoiceDatagrams;
import net.methanium.veiled.hosting.protocol.voice.VoiceGrant;

import java.io.*;
import java.net.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import net.methanium.veiled.hosting.HostingConfiguration;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.hosting.relay.RelayControl;
import net.methanium.veiled.hosting.transport.*;
import net.minecraft.network.Connection;
import static net.methanium.veiled.hosting.protocol.relay.RelayMessages.*;

public final class GuestAttempt implements AutoCloseable {
    private final OwnedResources resources=new OwnedResources();
    private final ExecutorService acceptor=Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService deadlines=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-Guest-Deadlines").factory());
    private final AtomicReference<Connection> connection=new AtomicReference<>();
    private final AtomicReference<RelayClientVoiceSocket> voiceSocket=new AtomicReference<>();
    private final SessionDescriptor expected;
    private final JoinRoute route;
    private final AtomicBoolean closed=new AtomicBoolean();
    private volatile InetSocketAddress endpoint;
    private VoiceDatagrams voice;
    private volatile boolean handedOff;
    public GuestAttempt(SessionDescriptor expected,JoinRoute route) { this.expected=expected; this.route=route; }
    public SessionDescriptor expected() { return expected; }
    public JoinRoute route() { return route; }
    public boolean closed() { return closed.get(); }
    public void direct(InetSocketAddress endpoint) { this.endpoint=endpoint; }
    public InetSocketAddress endpoint() { return endpoint; }
    public boolean handedOff() { return handedOff; }
    public void handOff() { if (closed.get()) throw new IllegalStateException("Join cancelled"); handedOff=true; }
    public void openRelay(HostingConfiguration config,JoinCode code) throws Exception {
        var control=resources.own(new RelayControl(config.relayHost(),config.relayControlPort(),config.relayTls(),resources,frame -> ended(),this::ended));
        control.send(GUEST,out -> HostingProtocol.text(out,HostingProtocol.RELAY,128));
        var id=new AttemptId(UUID.randomUUID());
        var response=control.request(JOIN,GRANTED,out -> {
            HostingProtocol.text(out,code.value(),4); HostingProtocol.session(out,expected.key()); HostingProtocol.uuid(out,id.value());
            HostingProtocol.compatibility(out,HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()));
        });
        var in=response.input(); SessionKey key=HostingProtocol.session(in); PeerId peer=new PeerId(HostingProtocol.uuid(in));
        SecretToken ticket=new SecretToken(HostingProtocol.text(in,43)); VoiceGrant grant=VoiceGrant.read(in); HostingProtocol.end(in);
        if (!key.equals(expected.key()) || !grant.session().equals(key) || !grant.peer().equals(peer)) throw new IOException("Relay grant changed target");
        voice=resources.own(new VoiceDatagrams(grant,new InetSocketAddress(config.relayHost(),config.relayVoicePort()),bytes -> {
            var active=voiceSocket.get(); if (active!=null) active.received(bytes);
        }, net.methanium.veiled.telemetry.HostingTelemetry.metrics(net.methanium.veiled.telemetry.HostingTelemetry.Component.GUEST_VOICE).observer()));
        var data=TcpClient.connect(config.relayHost(),config.relayDataPort(),config.relayTls(),resources);
        HostingProtocol.writeFrame(data.getOutputStream(),ATTACH,HostingProtocol.encode(out -> {
            out.writeByte(TicketPurpose.GUEST_GAME_ATTACH.ordinal()); HostingProtocol.text(out,ticket.wireValue(),43);
        }));
        var ready=HostingProtocol.readFrame(data.getInputStream()); if (ready.kind()!=STREAM_READY) throw new IOException("Relay pairing failed"); HostingProtocol.end(ready.input());
        var listener=resources.own(new ServerSocket()); listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0),1); listener.setSoTimeout(30_000);
        endpoint=(InetSocketAddress)listener.getLocalSocketAddress();
        acceptor.execute(() -> {
            try {
                var minecraft=resources.own(listener.accept()); listener.close();
                var pipe=resources.own(new SocketPipe(minecraft,data,this::ended,deadlines,acceptor,
                    net.methanium.veiled.telemetry.HostingTelemetry.metrics(net.methanium.veiled.telemetry.HostingTelemetry.Component.GUEST_PIPE))); pipe.start();
            } catch (IOException | RuntimeException failure) { close(); }
        });
    }
    public synchronized void initializing(de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent event) {
        if (route!=JoinRoute.RELAY || closed.get()) return;
        if (event.getSocketImplementation()!=null) throw new IllegalStateException("Another client voice socket plugin is installed");
        var previous=voiceSocket.getAndSet(null); if (previous!=null) previous.close();
        var next=new RelayClientVoiceSocket(voice);
        voiceSocket.set(next);
        event.setSocketImplementation(next);
    }
    public void bind(Connection candidate) {
        if (handedOff && !closed.get() && endpoint!=null && endpoint.equals(candidate.getRemoteAddress())) connection.compareAndSet(null,candidate);
    }
    public boolean owns(Connection candidate) { return connection.get()==candidate; }
    public void disconnected(Connection candidate) { connection.compareAndSet(candidate,null); close(); }
    public boolean bound() { return connection.get()!=null; }
    /** Lets the game read the host's disconnect reason before the attempt closes. */
    private void ended() {
        try { deadlines.schedule(this::close,500,TimeUnit.MILLISECONDS); }
        catch (RejectedExecutionException alreadyClosed) { close(); }
    }
    @Override public synchronized void close() {
        if (!closed.compareAndSet(false,true)) return;
        var wrapper=voiceSocket.getAndSet(null); if (wrapper!=null) wrapper.close();
        Connection active=connection.getAndSet(null);
        if (active!=null && active.isConnected()) active.disconnect(net.minecraft.network.chat.Component.translatable("hosting.veiled.stopped"));
        try { resources.close(); }
        catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Private join cleanup failed",failure); }
        finally { deadlines.shutdownNow(); acceptor.shutdownNow(); voiceSocket.set(null); voice=null; }
    }
}
