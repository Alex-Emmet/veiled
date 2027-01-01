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

    public sealed interface Row permits Point, Link, Policy, Approval {}
    public record Point(PathPoint point) implements Row {}
    public record Link(PathLink link) implements Row {}
    public record Policy(DestinationKey destination, UUID objectId) implements Row {
        public String identity() { return objectId == null ? destination.digest() : objectId.toString(); }
    }
    public record Approval(String identity, UUID point) implements Row {}
    public record Change(Row row, boolean remove) {}

    public static final class Cursor {
        private final PathNetworkDefinition source;
        private int point, link, policy, binding, approval;

        public Cursor(PathNetworkDefinition source) { this.source = source; }

        public Row next() {
            if (point < source.points().size()) return new Point(source.points().get(point++));
            if (link < source.links().size()) return new Link(source.links().get(link++));
            if (policy < source.destinationBindings().size()) {
                var entry = source.destinationBindings().get(policy++);
                return new Policy(entry.destination(), entry.objectId());
            }
            while (binding < source.destinationBindings().size()) {
                var entry = source.destinationBindings().get(binding);
                if (approval < entry.pointIds().size())
                    return new Approval(entry.identity(), entry.pointIds().get(approval++));

                approval = 0;
                binding++;
            }
            return null;
        }
    }

    public static int compare(Row first, Row second) {
        int type = Integer.compare(tag(first), tag(second));
        if (type != 0) return type;
        return switch (first) {
            case Point point -> point.point().id().compareTo(((Point) second).point().id());
            case Link link -> link.link().id().compareTo(((Link) second).link().id());
            case Policy policy -> policy.identity().compareTo(((Policy) second).identity());
            case Approval approval -> {
                var other = (Approval) second;
                int destination = approval.identity().compareTo(other.identity());
                yield destination == 0 ? approval.point().compareTo(other.point()) : destination;
            }
        };
    }

    private static int tag(Row row) {
        return switch (row) {
            case Point ignored -> 1;
            case Link ignored -> 2;
            case Policy ignored -> 3;
            case Approval ignored -> 4;
        };
    }

    public static byte[] encode(List<Change> changes) {
        if (changes.size() > PathSourceProtocol.CHUNK_ROWS) throw new IllegalArgumentException("Oversized path source page");
        var out = new FriendlyByteBuf(Unpooled.buffer(64, PathSourceProtocol.CHUNK_BYTES));
        try {
            out.writeVarInt(changes.size());
            for (var change : changes) {
                out.writeByte(tag(change.row()) | (change.remove() ? 8 : 0));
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
                        PathNetworkViewCodec.writePreference(out, link.preference());
                    }
                    case Policy row -> {
                        PathNetworkViewCodec.writeDestination(out, row.destination());
                        out.writeBoolean(row.objectId() != null);
                        if (row.objectId() != null) out.writeUUID(row.objectId());
                    }
                    case Approval row -> {
                        UUID objectId = row.identity().length() == 36 ? UUID.fromString(row.identity()) : null;
                        out.writeBoolean(objectId != null);
                        if (objectId == null) PathNetworkViewCodec.writeDestination(out, new DestinationKey(row.identity()));
                        else out.writeUUID(objectId);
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
        return decode(bytes, PathSourceProtocol.CHUNK_ROWS);
    }

    public static List<Change> decode(byte[] bytes, int maxRows) {
        if (bytes.length > PathSourceProtocol.CHUNK_BYTES) throw new IllegalArgumentException("Oversized path source page");
        var in = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            int count = in.readVarInt();
            if (count < 0 || count > Math.min(maxRows, PathSourceProtocol.CHUNK_ROWS) || count > in.readableBytes() / 34)
                throw new IllegalArgumentException("Invalid path source page row count");
            var changes = new ArrayList<Change>(count);
            for (int index = 0; index < count; index++) {
                int tag = in.readUnsignedByte();
                if (tag > 12) throw new IllegalArgumentException("Unknown path source row");
                Row row = switch (tag & 7) {
                    case 1 -> new Point(new PathPoint(in.readUUID(), in.readDouble(), in.readDouble(), in.readDouble()));
                    case 2 -> new Link(new PathLink(in.readUUID(), in.readUUID(), in.readUUID(),
                        PathNetworkViewCodec.readDirection(in), PathNetworkViewCodec.readPreference(in)));
                    case 3 -> new Policy(PathNetworkViewCodec.readDestination(in), in.readBoolean() ? in.readUUID() : null);
                    case 4 -> new Approval(in.readBoolean() ? in.readUUID().toString()
                        : PathNetworkViewCodec.readDestination(in).digest(), in.readUUID());
                    default -> throw new IllegalArgumentException("Unknown path source row");
                };
                changes.add(new Change(row, (tag & 8) != 0));
            }
            if (in.isReadable()) throw new IllegalArgumentException("Trailing path source bytes");
            return changes;
        } finally {
            in.release();
        }
    }
}
