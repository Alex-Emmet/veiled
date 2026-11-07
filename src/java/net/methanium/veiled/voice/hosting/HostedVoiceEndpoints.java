package net.methanium.veiled.voice.hosting;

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
    public static synchronized void starting(VoicechatServerStartingEvent event) {
        var context=HostedServerContexts.onlyHosted();
        if (context==null) return;
        if (event.getSocketImplementation()!=null) throw new IllegalStateException("Managed hosting cannot replace another voice socket plugin");
        // SVC's mtu_size limits Opus data, not its complete encrypted UDP packet.
        int mtu=event.getVoicechat().getServerConfig().getInt("mtu_size",1024);
        if (mtu<=0 || mtu>1024) throw new IllegalStateException("Private hosting requires an SVC Opus MTU of at most 1024 bytes");
        var socket=new Socket(context);
        if (SOCKETS.putIfAbsent(context.session(),socket)!=null) throw new IllegalStateException("The managed voice socket is already starting");
        event.setSocketImplementation(socket);
    }
    public static void stopped(VoicechatServerStoppedEvent event) {
        // The event API has no server identity. A late stop must never close a later generation.
        synchronized (HostedVoiceEndpoints.class) { SOCKETS.values().removeIf(Socket::isClosed); }
    }
    public static void close(SessionKey session) {
        Socket socket; synchronized (HostedVoiceEndpoints.class) { socket=SOCKETS.remove(session); }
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
            synchronized (HostedVoiceEndpoints.class) { ENDPOINTS.put(context.session(),new InetSocketAddress(reachable,candidate.getLocalPort())); }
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
            synchronized (HostedVoiceEndpoints.class) { ENDPOINTS.remove(context.session()); SOCKETS.remove(context.session(),this); }
            if (socket!=null) socket.close();
        }
    }
}
