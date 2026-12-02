package net.methanium.veiled.infrastructure.voice.hosting;

import java.net.SocketException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Objects;
import net.methanium.veiled.hosting.transport.TransportObserver;

public final class VoicePacketInbox implements AutoCloseable {
    private record Entry(OwnedUdpPacket packet,long at) {}
    private final ArrayDeque<Entry> packets=new ArrayDeque<>();
    private int bytes;
    private boolean closed;
    private final TransportObserver observer;
    public VoicePacketInbox() { this(TransportObserver.NONE); }
    public VoicePacketInbox(TransportObserver observer) { this.observer = TransportObserver.isolated(Objects.requireNonNull(observer)); }
    public synchronized boolean offer(OwnedUdpPacket packet) {
        var direction = TransportObserver.Direction.INBOUND;
        if (closed) { observer.drop(direction, TransportObserver.Drop.CLOSED); return false; }
        if (packets.size()>=64) { observer.drop(direction, TransportObserver.Drop.QUEUE_FULL); return false; }
        if (packet.bytes()>64*1200-bytes) { observer.drop(direction, TransportObserver.Drop.BYTE_LIMIT); return false; }
        packets.addLast(new Entry(packet,System.nanoTime())); bytes+=packet.bytes();
        observer.queueDepth(direction, packets.size(), bytes); notifyAll(); return true;
    }
    public synchronized OwnedUdpPacket take() throws InterruptedException, SocketException {
        while (true) {
            while (!closed && packets.isEmpty()) wait();
            if (closed) throw new SocketException("Voice inbox closed");
            Entry entry=packets.removeFirst(); bytes-=entry.packet().bytes();
            long age=System.nanoTime()-entry.at();
            observer.queueDepth(TransportObserver.Direction.INBOUND, packets.size(), bytes);
            if (age >= 0) observer.queueAge(TransportObserver.Direction.INBOUND, age);
            if (age>=0 && age<Duration.ofMillis(150).toNanos()) return entry.packet();
            observer.drop(TransportObserver.Direction.INBOUND, TransportObserver.Drop.EXPIRED);
        }
    }
    @Override public synchronized void close() {
        if (closed) return;
        closed=true;
        for (int i=0; i<packets.size(); i++) observer.drop(TransportObserver.Direction.INBOUND, TransportObserver.Drop.CLOSED);
        packets.clear(); bytes=0;
        observer.queueDepth(TransportObserver.Direction.INBOUND, 0, 0);
        notifyAll();
    }
}
