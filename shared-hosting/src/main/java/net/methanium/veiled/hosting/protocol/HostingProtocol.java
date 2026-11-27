package net.methanium.veiled.hosting.protocol;

import net.methanium.veiled.hosting.protocol.relay.RelayFrame;
import net.methanium.veiled.hosting.protocol.session.Compatibility;
import net.methanium.veiled.hosting.protocol.session.HostedSessionId;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.UUID;

public final class HostingProtocol {
    public static final int MAJOR = 3;
    public static final int MAX_FRAME = 8192;
    public static final String WIRE = "veiled-private-wire-v14";
    public static final String CONTENT = "veiled-precompiled-match-v1";
    public static final String VOICE = "veiled-relay-voice-v1";
    public static final String RELAY = "veiled-relay-v5";
    public static final int MAX_RELAY_ROOM_PEERS = 16;
    private HostingProtocol() {}

    public static Compatibility compatibility(String minecraft) { return new Compatibility(minecraft, WIRE, CONTENT, VOICE, RELAY); }
    public static void text(DataOutput out, String value, int maximum) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maximum || value.codePoints().anyMatch(Character::isISOControl)) throw new IOException("Text limit");
        out.writeShort(bytes.length);
        out.write(bytes);
    }
    public static String text(DataInput in, int maximum) throws IOException {
        int count = in.readUnsignedShort();
        if (count > maximum) throw new IOException("Text limit");
        byte[] bytes = new byte[count];
        in.readFully(bytes);
        String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        if (value.codePoints().anyMatch(Character::isISOControl)) throw new IOException("Control character");
        return value;
    }
    public static void uuid(DataOutput out, UUID id) throws IOException { out.writeLong(id.getMostSignificantBits()); out.writeLong(id.getLeastSignificantBits()); }
    public static UUID uuid(DataInput in) throws IOException { return new UUID(in.readLong(), in.readLong()); }
    public static void session(DataOutput out, SessionKey key) throws IOException { uuid(out, key.id().value()); out.writeLong(key.generation()); }
    public static SessionKey session(DataInput in) throws IOException { return new SessionKey(new HostedSessionId(uuid(in)), in.readLong()); }
    public static void compatibility(DataOutput out, Compatibility value) throws IOException {
        text(out, value.minecraftVersion(), 128); text(out, value.veiledWireContract(), 128); text(out, value.contentContract(), 128);
        text(out, value.voiceContract(), 128); text(out, value.relayContract(), 128);
    }
    public static Compatibility compatibility(DataInput in) throws IOException {
        return new Compatibility(text(in,128), text(in,128), text(in,128), text(in,128), text(in,128));
    }
    public static void end(DataInputStream in) throws IOException { if (in.read() != -1) throw new IOException("Trailing protocol data"); }
    public static byte[] encode(IOWriter writer) throws IOException {
        var bytes = new ByteArrayOutputStream();
        writer.write(new DataOutputStream(bytes));
        if (bytes.size() > MAX_FRAME) throw new IOException("Frame limit");
        return bytes.toByteArray();
    }
    public static void writeFrame(OutputStream stream, int kind, byte[] payload) throws IOException {
        if (payload.length > MAX_FRAME - 4 || kind < 1 || kind > 255) throw new IOException("Frame limit");
        var out = new DataOutputStream(stream);
        out.writeInt(payload.length + 4); out.writeShort(MAJOR); out.writeShort(kind); out.write(payload); out.flush();
    }
    public static RelayFrame readFrame(InputStream stream) throws IOException {
        var in = new DataInputStream(stream);
        int length = in.readInt();
        if (length < 4 || length > MAX_FRAME || in.readUnsignedShort() != MAJOR) throw new IOException("Unsupported relay frame");
        int kind = in.readUnsignedShort();
        byte[] body = in.readNBytes(length - 4);
        if (body.length != length - 4) throw new EOFException("Truncated relay frame");
        return new RelayFrame(kind, body);
    }
}
