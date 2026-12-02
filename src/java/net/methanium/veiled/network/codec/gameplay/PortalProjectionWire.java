package net.methanium.veiled.network.codec.gameplay;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Bounds;
import net.methanium.veiled.spatial.portal.PortalProjectionKey;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class PortalProjectionWire {
    private PortalProjectionWire() {}

    public static void writeKey(RegistryFriendlyByteBuf out, PortalProjectionKey key) {
        out.writeUUID(key.matchId());
        out.writeUUID(key.contextId().value());
        out.writeVarLong(key.contextSequence());
        out.writeVarLong(key.geometryRevision());
        out.writeVarLong(key.policyRevision());
        out.writeVarLong(key.audienceGeneration());
    }

    public static PortalProjectionKey readKey(RegistryFriendlyByteBuf in) {
        return new PortalProjectionKey(in.readUUID(), new SpatialContextId(in.readUUID()), in.readVarLong(),
            in.readVarLong(), in.readVarLong(), in.readVarLong());
    }

    public static void writeAddress(RegistryFriendlyByteBuf out, Address address) {
        out.writeVarInt(address.x());
        out.writeVarInt(address.y());
        out.writeVarInt(address.z());
    }

    public static Address readAddress(RegistryFriendlyByteBuf in) {
        return new Address(in.readVarInt(), in.readVarInt(), in.readVarInt());
    }

    public static void writeHeader(RegistryFriendlyByteBuf out, PortalProjectionHeader header) {
        out.writeVarInt(header.format());
        writeKey(out, header.key());
        out.writeIdentifier(header.dimension());
        writeAddress(out, header.coverage().minimum());
        writeAddress(out, header.coverage().maximum());
        out.writeUtf(header.geometryRoot(), 64);
        out.writeUtf(header.policyRoot(), 64);
        out.writeUtf(header.overlayRoot(), 64);
        out.writeVarInt(header.phase().ordinal());
        out.writeBoolean(header.nightLocked());
        out.writeBoolean(header.administratorEligible());
    }

    public static PortalProjectionHeader readHeader(RegistryFriendlyByteBuf in) {
        int format = in.readVarInt();
        if (format != 1) throw new IllegalArgumentException("Unsupported portal page format");
        var key = readKey(in);
        var dimension = in.readIdentifier();
        var coverage = new Bounds(readAddress(in), readAddress(in));
        String geometryRoot = in.readUtf(64);
        String policyRoot = in.readUtf(64);
        String overlayRoot = in.readUtf(64);
        int phase = in.readVarInt();
        if (phase < 0 || phase >= MatchPhase.values().length)
            throw new IllegalArgumentException("Invalid portal projection phase");
        return new PortalProjectionHeader(format, key, dimension, coverage, geometryRoot, policyRoot, overlayRoot,
            MatchPhase.values()[phase], in.readBoolean(), in.readBoolean());
    }
}
