package net.methanium.veiled.network.codec.cartography;

import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.UUID;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class PathPreviewPieces {
    private PathPreviewPieces() {}

    public static void write(ByteBuf buffer, Piece piece) {
        buffer.writeBoolean(piece.destination() != null);
        if (piece.destination() == null) writeId(buffer, piece.linkId());
        else {
            buffer.writeBytes(HexFormat.of().parseHex(piece.destination().digest()));
            buffer.writeBoolean(piece.destinationId() != null);
            if (piece.destinationId() != null) writeId(buffer, piece.destinationId());
        }
        writeId(buffer, piece.fromId());
        buffer.writeLong(piece.index());
        buffer.writeLong(piece.total());
        buffer.writeByte(piece.traversalId());
        buffer.writeByte(piece.vertices().size());
        buffer.writeByte(piece.portals().size());
        for (var vertex : piece.vertices()) buffer.writeDouble(vertex.x).writeDouble(vertex.y).writeDouble(vertex.z);
        for (var portal : piece.portals()) buffer.writeLong(portal.asLong());
    }

    public static Piece read(ByteBuf buffer) {
        boolean approach = buffer.readBoolean();
        var link = approach ? null : readId(buffer);
        DestinationKey destination = null;
        UUID destinationId = null;
        if (approach) {
            var digest = new byte[32];
            buffer.readBytes(digest);
            destination = new DestinationKey(HexFormat.of().formatHex(digest));
            if (buffer.readBoolean()) destinationId = readId(buffer);
        }
        var from = readId(buffer);
        long index = buffer.readLong(), total = buffer.readLong();
        int traversal = buffer.readUnsignedByte(), vertices = buffer.readUnsignedByte(), portals = buffer.readUnsignedByte();
        if (vertices < 2 || vertices > 5 || portals > 16
                || vertices * 24 + portals * 8 > buffer.readableBytes())
            throw new IllegalArgumentException("Invalid path preview piece shape");

        var positions = new ArrayList<Vec3>(vertices);
        for (int i = 0; i < vertices; i++) positions.add(new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble()));
        var doors = new ArrayList<BlockPos>(portals);
        for (int i = 0; i < portals; i++) doors.add(BlockPos.of(buffer.readLong()));
        return new Piece(link, destination, destinationId, from, index, total, traversal, positions, doors);
    }

    private static void writeId(ByteBuf buffer, UUID id) {
        buffer.writeLong(id.getMostSignificantBits()).writeLong(id.getLeastSignificantBits());
    }

    private static UUID readId(ByteBuf buffer) { return new UUID(buffer.readLong(), buffer.readLong()); }
}
