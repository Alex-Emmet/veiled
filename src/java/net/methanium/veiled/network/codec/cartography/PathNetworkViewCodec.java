package net.methanium.veiled.network.codec.cartography;

import java.util.ArrayList;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class PathNetworkViewCodec {
    private static final int POINT_BYTES = 40;
    private static final int LINK_BYTES = 49;
    private static final int MAX_BYTES = 2 * Integer.BYTES + PathNetworkDefinition.MAX_POINTS * POINT_BYTES
        + PathNetworkDefinition.MAX_LINKS * LINK_BYTES;

    private PathNetworkViewCodec() {}

    static void write(RegistryFriendlyByteBuf buffer, PathNetworkDefinition paths) {
        int start = buffer.writerIndex();
        buffer.writeInt(paths.points().size());
        for (var point : paths.points()) {
            buffer.writeUUID(point.id());
            buffer.writeDouble(point.x());
            buffer.writeDouble(point.y());
            buffer.writeDouble(point.z());
        }
        buffer.writeInt(paths.links().size());
        for (var link : paths.links()) {
            buffer.writeUUID(link.id());
            buffer.writeUUID(link.fromId());
            buffer.writeUUID(link.toId());
            writeDirection(buffer, link.direction());
        }
        if (buffer.writerIndex() - start > MAX_BYTES) throw new IllegalArgumentException("Oversized path snapshot");
    }

    static PathNetworkDefinition read(RegistryFriendlyByteBuf buffer) {
        int count = boundedCount(buffer, PathNetworkDefinition.MAX_POINTS, POINT_BYTES);
        var points = new ArrayList<PathPoint>(count);
        for (int i = 0; i < count; i++) {
            points.add(new PathPoint(buffer.readUUID(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble()));
        }
        count = boundedCount(buffer, PathNetworkDefinition.MAX_LINKS, LINK_BYTES);
        var links = new ArrayList<PathLink>(count);
        for (int i = 0; i < count; i++) {
            links.add(new PathLink(buffer.readUUID(), buffer.readUUID(), buffer.readUUID(), readDirection(buffer)));
        }
        return new PathNetworkDefinition(points, links);
    }

    private static int boundedCount(RegistryFriendlyByteBuf buffer, int maximum, int bytesPerItem) {
        int count = buffer.readInt();
        if (count < 0 || count > maximum || count * bytesPerItem > buffer.readableBytes())
            throw new IllegalArgumentException("Invalid path snapshot size");
        return count;
    }

    public static void writeDirection(RegistryFriendlyByteBuf buffer, PathLink.Direction direction) {
        buffer.writeByte(switch (direction) {
            case FORWARD -> 1;
            case BOTH -> 2;
        });
    }

    public static PathLink.Direction readDirection(RegistryFriendlyByteBuf buffer) {
        return switch (buffer.readUnsignedByte()) {
            case 1 -> PathLink.Direction.FORWARD;
            case 2 -> PathLink.Direction.BOTH;
            default -> throw new IllegalArgumentException("Invalid path direction");
        };
    }
}
