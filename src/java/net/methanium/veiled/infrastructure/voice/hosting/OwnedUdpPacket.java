package net.methanium.veiled.infrastructure.voice.hosting;

import java.net.SocketAddress;
import de.maxhenkel.voicechat.api.RawUdpPacket;

public final class OwnedUdpPacket implements RawUdpPacket {
    private final byte[] data;
    private final SocketAddress source;
    private final long timestamp;
    public OwnedUdpPacket(byte[] data, SocketAddress source) { this.data=data.clone(); this.source=source; timestamp=System.currentTimeMillis(); }
    @Override public byte[] getData() { return data.clone(); }
    @Override public SocketAddress getSocketAddress() { return source; }
    @Override public long getTimestamp() { return timestamp; }
    public int bytes() { return data.length; }
}
