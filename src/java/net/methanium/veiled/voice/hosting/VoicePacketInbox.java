package net.methanium.veiled.voice.hosting;

import java.net.SocketException;
import java.time.Duration;
import java.util.ArrayDeque;

public final class VoicePacketInbox implements AutoCloseable {
    private record Entry(OwnedUdpPacket packet,long at) {}
    private final ArrayDeque<Entry> packets=new ArrayDeque<>();
    private int bytes;
    private boolean closed;
    public synchronized boolean offer(OwnedUdpPacket packet) {
        if (closed || packets.size()>=64 || packet.bytes()>64*1200-bytes) return false;
        packets.addLast(new Entry(packet,System.nanoTime())); bytes+=packet.bytes(); notifyAll(); return true;
    }
    public synchronized OwnedUdpPacket take() throws InterruptedException, SocketException {
        while (true) {
            while (!closed && packets.isEmpty()) wait();
            if (closed) throw new SocketException("Voice inbox closed");
            Entry entry=packets.removeFirst(); bytes-=entry.packet().bytes();
            long age=System.nanoTime()-entry.at();
            if (age>=0 && age<Duration.ofMillis(150).toNanos()) return entry.packet();
        }
    }
    @Override public synchronized void close() { closed=true; packets.clear(); bytes=0; notifyAll(); }
}
