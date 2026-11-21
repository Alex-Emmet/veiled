package net.methanium.veiled.network.boundary;

import java.util.ArrayList;
import java.util.HashSet;
import net.methanium.veiled.position.boundary.BoundaryLimits;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.methanium.veiled.position.boundary.BoundarySnapshot;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.VerticalPolicy;
import net.methanium.veiled.spatial.BoundaryUpdate;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.network.FriendlyByteBuf;

// Complete replacement snapshots, bounded before every allocation.
public final class BoundaryCodecs {
    private BoundaryCodecs() {}

    public static void writeUpdate(FriendlyByteBuf out, BoundaryUpdate update) {
        int start = out.writerIndex();
        out.writeUUID(update.contextId().value());
        out.writeVarLong(update.contextSequence());
        out.writeVarLong(update.boundaryRevision());
        writeSnapshot(out, update.snapshot());
        if (out.writerIndex() - start > BoundaryLimits.MAX_PAYLOAD_BYTES)
            throw new IllegalArgumentException("Boundary payload exceeds limit");
    }

    public static BoundaryUpdate readUpdate(FriendlyByteBuf in) {
        int start = in.readerIndex();
        var id = new SpatialContextId(in.readUUID());
        long sequence = in.readVarLong();
        long revision = in.readVarLong();
        if (sequence < 0 || revision < 0) throw new IllegalArgumentException("Negative boundary ordering");
        BoundarySnapshot snapshot = readSnapshot(in);
        if (in.readerIndex() - start > BoundaryLimits.MAX_PAYLOAD_BYTES)
            throw new IllegalArgumentException("Boundary payload exceeds limit");
        return new BoundaryUpdate(id, sequence, revision, snapshot);
    }

    static void writeSnapshot(FriendlyByteBuf out, BoundarySnapshot snapshot) {
        var volumes = snapshot.volumes();
        requireVolumeCount(volumes.size());
        out.writeVarInt(volumes.size());
        for (BoundaryVolume volume : volumes) {
            out.writeUtf(volume.id(), BoundaryLimits.MAX_VOLUME_ID_CHARS);
            out.writeByte(volume.reason().wireTag());
            BoundaryShapeCodecs.write(out, volume.geometry());
            writeVerticalPolicy(out, volume.verticalPolicy());
        }
    }

    static BoundarySnapshot readSnapshot(FriendlyByteBuf in) {
        int count = in.readVarInt();
        requireVolumeCount(count);
        var volumes = new ArrayList<BoundaryVolume>(count);
        var ids = new HashSet<String>();
        for (int index = 0; index < count; index++) {
            String id = in.readUtf(BoundaryLimits.MAX_VOLUME_ID_CHARS);
            if (id.isBlank() || !ids.add(id)) throw new IllegalArgumentException("Invalid or duplicate boundary ID");
            var reason = BoundaryReason.fromWire(in.readUnsignedByte());
            var geometry = BoundaryShapeCodecs.read(in);
            var vertical = readVerticalPolicy(in);
            volumes.add(new BoundaryVolume(id, reason, geometry, vertical));
        }
        return new BoundarySnapshot(volumes);
    }

    private static void requireVolumeCount(int count) {
        // Zero is valid: an empty snapshot is an explicit unrestricted state.
        if (count < 0 || count > BoundaryLimits.MAX_VOLUMES) throw new IllegalArgumentException("Invalid boundary volume count");
    }

    // Collision implements horizontal walls and recovery bands only, so solid bands are rejected on both ends.
    private static void writeVerticalPolicy(FriendlyByteBuf out, VerticalPolicy policy) {
        switch (policy) {
            case VerticalPolicy.Unbounded ignored -> out.writeByte(0);
            case VerticalPolicy.RecoveryBand band -> {
                out.writeByte(1);
                out.writeDouble(band.minFeetY());
                out.writeDouble(band.maxFeetY());
            }
            case VerticalPolicy.SolidBand ignored -> throw new IllegalArgumentException("Solid boundary bands are unsupported");
        }
    }

    private static VerticalPolicy readVerticalPolicy(FriendlyByteBuf in) {
        return switch (in.readUnsignedByte()) {
            case 0 -> new VerticalPolicy.Unbounded();
            case 1 -> new VerticalPolicy.RecoveryBand(BoundaryShapeCodecs.finite(in), BoundaryShapeCodecs.finite(in));
            case 2 -> throw new IllegalArgumentException("Solid boundary bands are unsupported");
            default -> throw new IllegalArgumentException("Unknown vertical policy");
        };
    }
}
