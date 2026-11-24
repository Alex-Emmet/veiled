package net.methanium.veiled.network.codec.cartography;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.network.payload.cartography.PathSourceProtocol;
import net.minecraft.network.FriendlyByteBuf;

public final class PathSourceRows {
    private PathSourceRows() {}

    public sealed interface Row permits Point, Link, Approval {}
    public record Point(PathPoint point) implements Row {}
    public record Link(PathLink link) implements Row {}
    public record Approval(DestinationKey destination, UUID point) implements Row {}
    public record Change(Row row, boolean remove) {}

    public static final class Cursor {
        private final PathNetworkDefinition source;
        private int point, link, binding, approval;

        public Cursor(PathNetworkDefinition source) { this.source = source; }

        public Row next() {
            if (point < source.points().size()) return new Point(source.points().get(point++));
            if (link < source.links().size()) return new Link(source.links().get(link++));
            if (binding >= source.destinationBindings().size()) return null;

            var entry = source.destinationBindings().get(binding);
            var row = new Approval(entry.destination(), entry.pointIds().get(approval++));
            if (approval == entry.pointIds().size()) {
                approval = 0;
                binding++;
            }
            return row;
        }
    }

    public static int compare(Row first, Row second) {
        int type = Integer.compare(tag(first), tag(second));
        if (type != 0) return type;
        return switch (first) {
            case Point point -> point.point().id().compareTo(((Point) second).point().id());
            case Link link -> link.link().id().compareTo(((Link) second).link().id());
            case Approval approval -> {
                var other = (Approval) second;
                int destination = approval.destination().digest().compareTo(other.destination().digest());
                yield destination == 0 ? approval.point().compareTo(other.point()) : destination;
            }
        };
    }

    private static int tag(Row row) {
        return switch (row) {
            case Point ignored -> 1;
            case Link ignored -> 2;
            case Approval ignored -> 3;
        };
    }

    public static byte[] encode(List<Change> changes) {
        if (changes.size() > PathSourceProtocol.CHUNK_ROWS) throw new IllegalArgumentException("Oversized path source page");
        var out = new FriendlyByteBuf(Unpooled.buffer(64, PathSourceProtocol.CHUNK_BYTES));
        try {
            out.writeVarInt(changes.size());
            for (var change : changes) {
                out.writeByte(tag(change.row()) | (change.remove() ? 4 : 0));
                switch (change.row()) {
                    case Point row -> {
                        var point = row.point();
                        out.writeUUID(point.id());
                        out.writeDouble(point.x());
                        out.writeDouble(point.y());
                        out.writeDouble(point.z());
                    }
                    case Link row -> {
                        var link = row.link();
                        out.writeUUID(link.id());
                        out.writeUUID(link.fromId());
                        out.writeUUID(link.toId());
                        PathNetworkViewCodec.writeDirection(out, link.direction());
                    }
                    case Approval row -> {
                        PathNetworkViewCodec.writeDestination(out, row.destination());
                        out.writeUUID(row.point());
                    }
                }
            }
            byte[] bytes = new byte[out.readableBytes()];
            out.readBytes(bytes);
            return bytes;
        } finally {
            out.release();
        }
    }

    public static List<Change> decode(byte[] bytes) {
        if (bytes.length > PathSourceProtocol.CHUNK_BYTES) throw new IllegalArgumentException("Oversized path source page");
        var in = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            int count = in.readVarInt();
            if (count < 0 || count > PathSourceProtocol.CHUNK_ROWS || count > in.readableBytes() / 41)
                throw new IllegalArgumentException("Invalid path source page row count");
            var changes = new ArrayList<Change>(count);
            for (int index = 0; index < count; index++) {
                int tag = in.readUnsignedByte();
                if (tag < 1 || tag > 7 || tag == 4) throw new IllegalArgumentException("Unknown path source row");
                Row row = switch (tag & 3) {
                    case 1 -> new Point(new PathPoint(in.readUUID(), in.readDouble(), in.readDouble(), in.readDouble()));
                    case 2 -> new Link(new PathLink(in.readUUID(), in.readUUID(), in.readUUID(), PathNetworkViewCodec.readDirection(in)));
                    case 3 -> new Approval(PathNetworkViewCodec.readDestination(in), in.readUUID());
                    default -> throw new IllegalArgumentException("Unknown path source row");
                };
                changes.add(new Change(row, (tag & 4) != 0));
            }
            if (in.isReadable()) throw new IllegalArgumentException("Trailing path source bytes");
            return changes;
        } finally {
            in.release();
        }
    }
}
