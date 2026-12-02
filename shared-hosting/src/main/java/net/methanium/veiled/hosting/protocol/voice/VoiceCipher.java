package net.methanium.veiled.hosting.protocol.voice;

import net.methanium.veiled.hosting.protocol.HostingProtocol;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Cipher;
import javax.crypto.spec.*;

/** AES-256-GCM, independent directional keys, fixed epoch, and a 64-packet replay window. */
public final class VoiceCipher {
    public static final class ReplayException extends IOException {
        public ReplayException() { super("Voice replay"); }
    }
    public static final class SequenceExhaustedException extends IOException {
        public SequenceExhaustedException() { super("Voice sequence exhausted"); }
    }
    public static final int MAX_PAYLOAD = 1200;
    public static final int HEADER_BYTES = 74;
    public static final int MAX_DATAGRAM = HEADER_BYTES + 16 + MAX_PAYLOAD;
    private static final int MAGIC = 0x56564331;
    private final VoiceGrant grant;
    private final boolean relay;
    private final AtomicLong sequence = new AtomicLong();
    private long highest = -1, seen;
    public VoiceCipher(VoiceGrant grant, boolean relay) { this.grant = grant; this.relay = relay; }
    public byte[] seal(byte[] payload) throws IOException {
        if (payload.length > MAX_PAYLOAD) throw new IOException("Voice payload limit");
        long serial = sequence.getAndUpdate(previous -> previous < 0 ? previous : previous + 1);
        if (serial < 0) throw new SequenceExhaustedException();
        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES);
        header.putInt(MAGIC).put((byte) HostingProtocol.MAJOR);
        uuid(header,grant.session().id().value()); header.putLong(grant.session().generation());
        uuid(header,grant.peer().value()); uuid(header,grant.association());
        header.put((byte)(relay ? 1 : 0)).putInt(0).putLong(serial);
        return crypt(Cipher.ENCRYPT_MODE, relay ? grant.downlinkKey() : grant.uplinkKey(), serial, header.array(), payload);
    }
    public synchronized byte[] open(byte[] packet) throws IOException {
        if (packet.length < HEADER_BYTES + 16 || packet.length > MAX_DATAGRAM) throw new IOException("Voice datagram limit");
        ByteBuffer in = ByteBuffer.wrap(packet);
        if (in.getInt() != MAGIC || in.get() != HostingProtocol.MAJOR || !uuid(in).equals(grant.session().id().value())
                || in.getLong() != grant.session().generation() || !uuid(in).equals(grant.peer().value())
                || !uuid(in).equals(grant.association()) || in.get() != (relay ? 0 : 1) || in.getInt() != 0) throw new IOException("Voice association mismatch");
        long serial = in.getLong();
        if (serial < 0 || highest >= serial && (highest - serial >= 64 || (seen & 1L << (highest - serial)) != 0)) throw new ReplayException();
        byte[] header = Arrays.copyOf(packet,HEADER_BYTES);
        byte[] result = crypt(Cipher.DECRYPT_MODE, relay ? grant.uplinkKey() : grant.downlinkKey(),serial,header,
            Arrays.copyOfRange(packet,HEADER_BYTES,packet.length));
        if (serial > highest) {
            long distance = serial - highest;
            seen = highest < 0 || distance >= 64 ? 1 : (seen << distance) | 1;
            highest = serial;
        } else seen |= 1L << (highest - serial);
        return result;
    }
    public static UUID association(byte[] packet) throws IOException {
        if (packet.length < HEADER_BYTES + 16 || packet.length > MAX_DATAGRAM) throw new IOException("Voice datagram limit");
        ByteBuffer in = ByteBuffer.wrap(packet); in.position(45); return uuid(in);
    }
    private static byte[] crypt(int mode, byte[] key, long sequence, byte[] header, byte[] data) throws IOException {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(sequence).array()));
            cipher.updateAAD(header);
            byte[] transformed = cipher.doFinal(data);
            return mode == Cipher.DECRYPT_MODE ? transformed : ByteBuffer.allocate(header.length+transformed.length).put(header).put(transformed).array();
        } catch (GeneralSecurityException invalid) { throw new IOException("Voice envelope authentication failed",invalid); }
    }
    private static void uuid(ByteBuffer out, UUID value) { out.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits()); }
    private static UUID uuid(ByteBuffer in) { return new UUID(in.getLong(),in.getLong()); }
}
