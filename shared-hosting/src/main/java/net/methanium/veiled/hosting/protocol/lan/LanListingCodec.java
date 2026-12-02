package net.methanium.veiled.hosting.protocol.lan;

import java.io.*;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;

public final class LanListingCodec {
    private static final int MAGIC = 0x564c414e, VERSION = 2;
    public static final int ANNOUNCE = 1, QUERY = 2, REPLY = 3;
    public record Packet(int kind, LanKey key, LanListing listing, int gamePort, int probePort, UUID nonce) {}
    private LanListingCodec() {}

    public static byte[] listing(int kind, LanListing value, int gamePort, int probePort, UUID nonce) throws IOException {
        if (kind != ANNOUNCE && kind != REPLY || gamePort < 1 || gamePort > 65535 || probePort < 1 || probePort > 65535)
            throw new IOException("Invalid listing packet");
        var bytes = new ByteArrayOutputStream(); var out = new DataOutputStream(bytes);
        header(out, kind); route(out, value.route()); out.writeShort(gamePort); out.writeShort(probePort);
        out.writeLong(value.revision()); HostingProtocol.text(out, value.hostName(), LanListing.NAME_BYTES);
        out.writeBoolean(value.mapName().isPresent()); if (value.mapName().isPresent()) HostingProtocol.text(out, value.mapName().orElseThrow(), LanListing.NAME_BYTES);
        HostingProtocol.compatibility(out, value.compatibility());
        var r = value.readiness();
        out.writeBoolean(r.gameListenerReady()); out.writeBoolean(r.identityGateReady()); out.writeBoolean(r.veiledAdmissionReady());
        out.writeBoolean(r.contentReady()); out.writeBoolean(r.voiceEndpointReady()); out.writeBoolean(r.relayGameReady()); out.writeBoolean(r.relayVoiceReady());
        out.writeInt(value.population().connected()); out.writeInt(value.population().capacity()); out.writeInt(value.population().freeGuestSlots());
        out.writeByte(switch (value.arrivalHint()) { case WAITING_ROOM -> 1; case PRIVATE_MATCH -> 2; case PUBLIC_LOBBY -> 3; case SERVER_WAITING -> 4; });
        out.writeBoolean(value.acceptingNewConnections());
        if (kind == REPLY) HostingProtocol.uuid(out, nonce);
        if (bytes.size() > LanProtocol.PROBE_BYTES) throw new IOException("LAN listing limit");
        return bytes.toByteArray();
    }
    public static byte[] query(LanKey key, UUID nonce) throws IOException {
        var bytes = new ByteArrayOutputStream(); var out = new DataOutputStream(bytes);
        header(out, QUERY); key(out, key); HostingProtocol.uuid(out, nonce);
        return java.util.Arrays.copyOf(bytes.toByteArray(), LanProtocol.PROBE_BYTES);
    }
    private static void header(DataOutput out, int kind) throws IOException { out.writeInt(MAGIC); out.writeShort(VERSION); out.writeByte(kind); }
    private static void key(DataOutput out, LanKey key) throws IOException {
        switch (key) {
            case LanKey.Managed managed -> { out.writeByte(1); HostingProtocol.session(out, managed.session()); }
            case LanKey.Dedicated dedicated -> { out.writeByte(2); HostingProtocol.uuid(out, dedicated.serverEpoch()); }
        }
    }
    private static LanKey key(DataInput in) throws IOException {
        return switch (in.readUnsignedByte()) {
            case 1 -> new LanKey.Managed(HostingProtocol.session(in));
            case 2 -> new LanKey.Dedicated(HostingProtocol.uuid(in));
            default -> throw new IOException("Invalid LAN route");
        };
    }
    private static void route(DataOutput out, LanRoute route) throws IOException {
        key(out, route.key());
        if (route instanceof LanRoute.Managed managed) HostingProtocol.text(out, managed.archiveSha256(), 64);
    }
    private static boolean readBoolean(DataInput in) throws IOException {
        return switch (in.readUnsignedByte()) {
            case 0 -> false;
            case 1 -> true;
            default -> throw new IOException("Invalid LAN boolean");
        };
    }
    public static Packet decode(byte[] bytes) throws IOException {
        if (bytes.length > LanProtocol.MAX_BYTES) throw new IOException("LAN datagram limit");
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readInt() != MAGIC || in.readUnsignedShort() != VERSION) throw new IOException("Unsupported LAN envelope");
        int kind = in.readUnsignedByte(); LanKey key = key(in);
        if (kind == QUERY) {
            UUID nonce = HostingProtocol.uuid(in);
            while (in.available() > 0) if (in.readByte() != 0) throw new IOException("Invalid query padding");
            if (bytes.length != LanProtocol.PROBE_BYTES) throw new IOException("Invalid query length");
            return new Packet(kind, key, null, 0, 0, nonce);
        }
        if (kind != ANNOUNCE && kind != REPLY) throw new IOException("Invalid packet kind");
        try {
            LanRoute route = switch (key) {
                case LanKey.Managed managed -> new LanRoute.Managed(managed.session(), HostingProtocol.text(in, 64));
                case LanKey.Dedicated dedicated -> new LanRoute.Dedicated(dedicated.serverEpoch());
            };
            int gamePort = in.readUnsignedShort(), probePort = in.readUnsignedShort();
            if (gamePort == 0 || probePort == 0) throw new IOException("Invalid LAN endpoint");
            long revision = in.readLong(); String host = HostingProtocol.text(in, LanListing.NAME_BYTES);
            Optional<String> map = readBoolean(in) ? Optional.of(HostingProtocol.text(in, LanListing.NAME_BYTES)) : Optional.empty();
            var compatibility = HostingProtocol.compatibility(in);
            var readiness = new JoinReadiness(readBoolean(in), readBoolean(in), readBoolean(in), readBoolean(in), readBoolean(in), readBoolean(in), readBoolean(in));
            var population = new LanPopulation(in.readInt(), in.readInt(), in.readInt());
            var arrival = switch (in.readUnsignedByte()) {
                case 1 -> LanArrivalHint.WAITING_ROOM; case 2 -> LanArrivalHint.PRIVATE_MATCH; case 3 -> LanArrivalHint.PUBLIC_LOBBY;
                case 4 -> LanArrivalHint.SERVER_WAITING;
                default -> throw new IOException("Invalid arrival hint");
            };
            boolean accepting = readBoolean(in); UUID nonce = kind == REPLY ? HostingProtocol.uuid(in) : null;
            HostingProtocol.end(in);
            return new Packet(kind, key, new LanListing(route, revision, host, map, compatibility, readiness, population, arrival, accepting), gamePort, probePort, nonce);
        } catch (IllegalArgumentException | NullPointerException invalid) { throw new IOException("Invalid LAN listing", invalid); }
    }
}
