package net.methanium.veiled.hosting.lan;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.methanium.veiled.hosting.protocol.*;

public final class LanDiscovery implements AutoCloseable {
    private record Probe(LanSessionPacket advertised,InetSocketAddress endpoint,long at) {}
    private record Seen(SessionDescriptor descriptor,InetSocketAddress endpoint,long at) {}
    private final MulticastSocket multicast;
    private final DatagramSocket probes;
    private final List<NetworkInterface> memberships;
    private final AtomicBoolean closed=new AtomicBoolean();
    private final ExecutorService receivers=Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledThreadPoolExecutor state=new ScheduledThreadPoolExecutor(1,Thread.ofPlatform().daemon().name("Veiled-LAN-State").factory());
    private final Semaphore queued=new Semaphore(64);
    private final Map<UUID,Probe> pending=new HashMap<>();
    private final Map<InetSocketAddress,Seen> seen=new HashMap<>();
    private final Map<InetSocketAddress,Long> queried=new HashMap<>();
    private final Compatibility compatibility;
    private final Consumer<List<LocalSession>> consumer;
    public LanDiscovery(Compatibility compatibility,Consumer<List<LocalSession>> consumer) throws IOException {
        this.compatibility=compatibility; this.consumer=consumer;
        multicast=new MulticastSocket(null); DatagramSocket candidate=null;
        try {
            multicast.setReuseAddress(true); multicast.bind(new InetSocketAddress(LanProtocol.PORT));
            memberships=LanInterfaces.ipv4();
            for (var network : memberships) multicast.joinGroup(new InetSocketAddress(InetAddress.getByName(LanProtocol.GROUP),LanProtocol.PORT),network);
            candidate=new DatagramSocket(); probes=candidate;
        } catch (IOException failure) { multicast.close(); if (candidate!=null) candidate.close(); state.shutdownNow(); receivers.shutdownNow(); throw failure; }
        state.setRemoveOnCancelPolicy(true);
        receivers.execute(() -> receive(multicast,true)); receivers.execute(() -> receive(probes,false));
        state.scheduleAtFixedRate(this::expire,1,1,TimeUnit.SECONDS);
    }
    private void receive(DatagramSocket socket,boolean announcement) {
        byte[] bytes=new byte[LanProtocol.MAX_BYTES+1];
        while (!closed.get()) {
            try {
                var packet=new DatagramPacket(bytes,bytes.length); socket.receive(packet); long at=System.nanoTime();
                if (packet.getLength()>LanProtocol.MAX_BYTES || !queued.tryAcquire()) continue;
                byte[] owned=Arrays.copyOfRange(packet.getData(),packet.getOffset(),packet.getOffset()+packet.getLength());
                InetSocketAddress source=(InetSocketAddress)packet.getSocketAddress();
                try { state.execute(() -> { try { process(owned,source,at,announcement); } finally { queued.release(); } }); }
                catch (RejectedExecutionException stopped) { queued.release(); }
            } catch (IOException stopped) { if (!closed.get()) close(); }
        }
    }
    private void process(byte[] bytes,InetSocketAddress source,long at,boolean announcement) {
        if (closed.get()) return;
        try {
            RelayFrame frame=LanProtocol.decode(bytes);
            if (frame.kind()!=(announcement?LanProtocol.ANNOUNCE:LanProtocol.REPLY)) return;
            var value=LanProtocol.session(frame);
            if (!compatibility.accepts(value.descriptor().compatibility(),JoinRoute.DIRECT_LAN)) return;
            if (announcement) {
                InetSocketAddress endpoint=new InetSocketAddress(source.getAddress(),value.probePort());
                long last=queried.getOrDefault(endpoint,0L);
                if (queried.containsKey(endpoint) && at-last<1_000_000_000L || pending.size()>=64 || queried.size()>=128 && !queried.containsKey(endpoint)) return;
                UUID nonce=UUID.randomUUID(); pending.put(nonce,new Probe(value,endpoint,at)); queried.put(endpoint,at);
                byte[] query=LanProtocol.query(value.descriptor().key(),nonce); probes.send(new DatagramPacket(query,query.length,endpoint));
            } else {
                Probe expected=pending.remove(value.nonce());
                if (expected==null || !expected.endpoint().equals(source) || !expected.advertised().descriptor().key().equals(value.descriptor().key())
                        || expected.advertised().gamePort()!=value.gamePort() || at-expected.at()>=2_000_000_000L || System.nanoTime()-at>=6_000_000_000L) return;
                var endpoint=new InetSocketAddress(source.getAddress(),value.gamePort());
                if (seen.size()>=64 && !seen.containsKey(endpoint)) return;
                seen.put(endpoint,new Seen(value.descriptor(),endpoint,at)); publish();
            }
        } catch (IOException | IllegalArgumentException malformed) { /* Discovery metadata is never player authentication. */ }
    }
    private void expire() {
        long now=System.nanoTime(); pending.values().removeIf(value -> now-value.at()>=2_000_000_000L);
        queried.values().removeIf(at -> now-at>=6_000_000_000L);
        if (seen.values().removeIf(value -> now-value.at()>=6_000_000_000L)) publish();
    }
    private void publish() {
        var grouped=new LinkedHashMap<SessionKey,List<Seen>>();
        for (var value : seen.values()) if (value.descriptor().acceptingPlayers()) grouped.computeIfAbsent(value.descriptor().key(),ignored -> new ArrayList<>()).add(value);
        consumer.accept(grouped.values().stream().map(values -> new LocalSession(values.getLast().descriptor(),values.stream().map(Seen::endpoint).toList(),values.stream().mapToLong(Seen::at).min().orElseThrow())).toList());
    }
    @Override public void close() {
        if (!closed.compareAndSet(false,true)) return;
        multicast.close(); probes.close(); state.shutdownNow(); receivers.shutdownNow();
    }
}
