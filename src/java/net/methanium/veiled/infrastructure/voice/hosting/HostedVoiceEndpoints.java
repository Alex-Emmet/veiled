package net.methanium.veiled.infrastructure.voice.hosting;

import net.methanium.veiled.hosting.protocol.session.SessionKey;
import net.methanium.veiled.hosting.protocol.session.SharingMode;

import java.net.*;
import java.util.*;
import de.maxhenkel.voicechat.api.*;
import de.maxhenkel.voicechat.api.events.*;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.server.hosting.*;

public final class HostedVoiceEndpoints {
    private static final Map<SessionKey,InetSocketAddress> ENDPOINTS=new HashMap<>();
    private static final Map<SessionKey,Socket> SOCKETS=new HashMap<>();
    private HostedVoiceEndpoints() {}
    public static synchronized InetSocketAddress get(SessionKey key) { return ENDPOINTS.get(key); }
    private static final Set<SessionKey> REPLACING = new HashSet<>();
    private static final Set<SessionKey> RETIRED = new HashSet<>();
    public static void starting(VoicechatServerStartingEvent event) {
        var context = HostedServerContexts.onlyHosted();
        if (context == null) return;
        if (event.getSocketImplementation() != null) throw new IllegalStateException("Managed hosting cannot replace another voice socket plugin");
        int mtu = event.getVoicechat().getServerConfig().getInt("mtu_size", 1024);
        if (mtu <= 0 || mtu > 1024) throw new IllegalStateException("Private hosting requires an SVC Opus MTU of at most 1024 bytes");
        Socket previous;
        synchronized (HostedVoiceEndpoints.class) {
            if (RETIRED.contains(context.session())) {
                var retired = new Socket(context);
                retired.close();
                event.setSocketImplementation(retired);
                return;
            }
            if (!REPLACING.add(context.session())) throw new IllegalStateException("Managed voice socket replacement is already in progress");
            previous = SOCKETS.get(context.session());
        }
        try {
            // SVC asks for the new socket before closing the old one during a port change.
            if (previous != null) previous.close();
            var replacement = new Socket(context);
            synchronized (HostedVoiceEndpoints.class) {
                if (RETIRED.contains(context.session()) || HostedServerContexts.onlyHosted() != context) {
                    replacement.closed = true;
                } else if (SOCKETS.putIfAbsent(context.session(), replacement) != null) {
                    replacement.closed = true;
                }
            }
            try { event.setSocketImplementation(replacement); }
            catch (RuntimeException | Error failure) { replacement.close(); throw failure; }
        } finally {
            synchronized (HostedVoiceEndpoints.class) { REPLACING.remove(context.session()); }
        }
    }
    public static void stopped(VoicechatServerStoppedEvent event) {
        // The event API has no server identity. A late stop must never close a later generation.
        synchronized (HostedVoiceEndpoints.class) {
            SOCKETS.entrySet().removeIf(entry -> {
                if (!entry.getValue().isClosed()) return false;
                ENDPOINTS.remove(entry.getKey());
                return true;
            });
        }
    }
    public static void close(SessionKey session) {
        Socket socket; synchronized (HostedVoiceEndpoints.class) { RETIRED.add(session); socket=SOCKETS.remove(session); ENDPOINTS.remove(session); }
        if (socket!=null) socket.close();
    }
    private static final class Socket implements VoicechatSocket {
        private final HostedServerContext context;
        private volatile DatagramSocket socket;
        private volatile boolean closed;
        private final byte[] receiveBuffer=new byte[65_508];
        Socket(HostedServerContext context) { this.context=context; }
        @Override public synchronized void open(int port,String bind) throws Exception {
            if (closed || socket!=null) throw new SocketException("Voice socket cannot reopen");
            InetAddress address=context.sharingMode()==SharingMode.INTERNET_ONLY ? InetAddress.getLoopbackAddress()
                : bind==null || bind.isBlank() || bind.equals("*") ? null : InetAddress.getByName(bind);
            DatagramSocket candidate=new DatagramSocket(new InetSocketAddress(address,port));
            socket=candidate;
            InetAddress reachable=address==null || address.isAnyLocalAddress() ? InetAddress.getLoopbackAddress() : address;
            synchronized (HostedVoiceEndpoints.class) {
                if (SOCKETS.get(context.session()) != this) {
                    candidate.close(); socket = null;
                    throw new SocketException("Voice socket ownership changed during open");
                }
                ENDPOINTS.put(context.session(),new InetSocketAddress(reachable,candidate.getLocalPort()));
            }
        }
        @Override public RawUdpPacket read() throws Exception {
            while (true) {
                var packet=new DatagramPacket(receiveBuffer,receiveBuffer.length);
                socket.receive(packet);
                if (packet.getLength()>65_507) continue;
                return new OwnedUdpPacket(Arrays.copyOfRange(packet.getData(),packet.getOffset(),packet.getOffset()+packet.getLength()),packet.getSocketAddress());
            }
        }
        @Override public void send(byte[] bytes,SocketAddress destination) throws Exception { socket.send(new DatagramPacket(bytes,bytes.length,destination)); }
        @Override public int getLocalPort() { DatagramSocket active=socket; return active==null ? -1 : active.getLocalPort(); }
        @Override public boolean isClosed() { DatagramSocket active=socket; return closed || active!=null && active.isClosed(); }
        @Override public synchronized void close() {
            if (closed) return; closed=true;
            synchronized (HostedVoiceEndpoints.class) {
                if (SOCKETS.remove(context.session(), this)) ENDPOINTS.remove(context.session());
            }
            if (socket!=null) socket.close();
        }
    }
}
