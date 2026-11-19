package net.methanium.veiled.hosting.lan;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.lan.LanProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayFrame;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import net.methanium.veiled.hosting.protocol.*;

public final class LanPublisher implements AutoCloseable {
    private final DatagramSocket probes;
    private final MulticastSocket announcements;
    private final List<NetworkInterface> networks;
    private final AtomicReference<SessionDescriptor> snapshot;
    private final int gamePort;
    private final AtomicBoolean closed=new AtomicBoolean();
    private final ScheduledExecutorService announcer=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-LAN-Publisher").factory());
    private final ExecutorService receiver=Executors.newVirtualThreadPerTaskExecutor();
    public LanPublisher(SessionDescriptor initial,int gamePort) throws IOException {
        this.gamePort=gamePort; snapshot=new AtomicReference<>(initial); networks=LanInterfaces.ipv4();
        probes=new DatagramSocket(0); MulticastSocket candidate=null;
        try { candidate=new MulticastSocket(); candidate.setTimeToLive(1); announcements=candidate; }
        catch (IOException failure) { probes.close(); if (candidate!=null) candidate.close(); throw failure; }
        announcer.scheduleAtFixedRate(this::announce,0,2,TimeUnit.SECONDS); receiver.execute(this::receive);
    }
    public void snapshot(SessionDescriptor next) { if (!next.key().equals(snapshot.get().key())) throw new IllegalArgumentException("LAN session changed"); snapshot.set(next); }
    private void announce() {
        if (closed.get()) return;
        try {
            byte[] bytes=LanProtocol.announcement(LanProtocol.ANNOUNCE,snapshot.get(),gamePort,probes.getLocalPort(),null);
            for (var network : networks) {
                try {
                    announcements.setNetworkInterface(network);
                    announcements.send(new DatagramPacket(bytes,bytes.length,InetAddress.getByName(LanProtocol.GROUP),LanProtocol.PORT));
                } catch (IOException ignored) { /* Continue announcing on the remaining interfaces. */ }
            }
        } catch (IOException ignored) { /* Discovery can be unavailable on an interface without stopping the host. */ }
    }
    private void receive() {
        byte[] bytes=new byte[LanProtocol.MAX_BYTES+1]; long window=System.nanoTime(); int count=0;
        while (!closed.get()) {
            try {
                var packet=new DatagramPacket(bytes,bytes.length); probes.receive(packet);
                long now=System.nanoTime(); if (now-window>1_000_000_000L) { window=now; count=0; }
                if (++count>64 || packet.getLength()!=LanProtocol.PROBE_BYTES) continue;
                RelayFrame frame=LanProtocol.decode(Arrays.copyOfRange(packet.getData(),packet.getOffset(),packet.getOffset()+packet.getLength()));
                if (frame.kind()!=LanProtocol.QUERY) continue;
                var in=frame.input(); SessionKey key=HostingProtocol.session(in); UUID nonce=HostingProtocol.uuid(in);
                if (!key.equals(snapshot.get().key())) continue;
                while (in.available()>0) if (in.readByte()!=0) throw new IOException("Invalid probe padding");
                byte[] reply=LanProtocol.announcement(LanProtocol.REPLY,snapshot.get(),gamePort,probes.getLocalPort(),nonce);
                if (reply.length<=packet.getLength()) probes.send(new DatagramPacket(reply,reply.length,packet.getSocketAddress()));
            } catch (IOException | IllegalArgumentException invalid) { /* Invalid probes have no side effects. */ }
        }
    }
    @Override public void close() { if (closed.compareAndSet(false,true)) { probes.close(); announcements.close(); announcer.shutdownNow(); receiver.shutdownNow(); } }
}
