package net.methanium.veiled.client.hosting;

import java.net.*;
import java.util.concurrent.atomic.*;
import de.maxhenkel.voicechat.api.*;
import net.methanium.veiled.hosting.protocol.voice.VoiceDatagrams;
import net.methanium.veiled.infrastructure.voice.hosting.*;

public final class RelayClientVoiceSocket implements ClientVoicechatSocket,AutoCloseable {
    private final VoiceDatagrams transport;
    private final VoicePacketInbox inbox=new VoicePacketInbox(
        net.methanium.veiled.telemetry.HostingTelemetry.metrics(net.methanium.veiled.telemetry.HostingTelemetry.Component.VOICE_INBOX).observer());
    private final AtomicReference<SocketAddress> source=new AtomicReference<>();
    private final AtomicBoolean opened=new AtomicBoolean(),closed=new AtomicBoolean();
    public RelayClientVoiceSocket(VoiceDatagrams transport) { this.transport=transport; }
    public void received(byte[] bytes) { SocketAddress address=source.get(); if (address!=null && !closed.get()) inbox.offer(new OwnedUdpPacket(bytes,address)); }
    @Override public void open() throws Exception { if (closed.get() || !opened.compareAndSet(false,true)) throw new SocketException("Voice socket cannot reopen"); }
    @Override public void send(byte[] bytes,SocketAddress address) throws Exception {
        if (!opened.get() || closed.get()) throw new SocketException("Voice socket closed");
        source.compareAndSet(null,address);
        if (!address.equals(source.get())) throw new SocketException("Voice destination changed during a session");
        transport.trySend(bytes);
    }
    @Override public RawUdpPacket read() throws Exception { return inbox.take(); }
    @Override public boolean isClosed() { return closed.get(); }
    @Override public void close() { if (closed.compareAndSet(false,true)) inbox.close(); }
}
