package net.methanium.veiled.spatial.navigation.path;

import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.minecraft.world.phys.Vec3;

public final class RoadAssetKeyCodec {
    public static final int BYTES = 49;

    private RoadAssetKeyCodec() {}

    public static byte[] encode(RoadAssetKey key) {
        var out = ByteBuffer.allocate(BYTES);
        switch (key) {
            case RoadAssetKey.Point(var id) -> putId(out.put((byte) 0), id);
            case RoadAssetKey.Spatial(var coordinate, var ordinal) -> out.put((byte) 1).putLong(coordinate.value()).putLong(ordinal);
            case RoadAssetKey.Outgoing(var point, var ordinal) -> putId(out.put((byte) 2), point).putLong(ordinal);
            case RoadAssetKey.Destination(var destination) -> putDestination(out.put((byte) 3), destination);
            case RoadAssetKey.Approach(var point, var destination) -> putDestination(putId(out.put((byte) 4), point), destination);
            case RoadAssetKey.Dependencies(var passage, var ordinal) -> out.put((byte) 5).putLong(passage).putLong(ordinal);
            case RoadAssetKey.Geometry(var passage, var ordinal) -> out.put((byte) 6).putLong(passage).putLong(ordinal);
            case RoadAssetKey.Interior(var coordinate, var ordinal) -> out.put((byte) 7).putLong(coordinate.value()).putLong(ordinal);
            case RoadAssetKey.Policy(var destination, var page) -> putDestination(out.put((byte) 8), destination).putLong(page);
            case RoadAssetKey.Suffix(var passage, var ordinal) -> out.put((byte) 9).putLong(passage).putLong(ordinal);
            case RoadAssetKey.EntryJoin(var binding) -> putId(out.put((byte) 10), binding);
            case RoadAssetKey.EntryOrigin(var origin, var ordinal) ->
                out.put((byte) 11).putDouble(origin.x).putDouble(origin.y).putDouble(origin.z).putLong(ordinal);
            case RoadAssetKey.InteriorOrigin(var origin) -> out.put((byte) 12).putDouble(origin.x).putDouble(origin.y).putDouble(origin.z);
        }
        return out.array();
    }

    public static RoadAssetKey decode(byte[] bytes) {
        if (bytes.length != BYTES) throw new IllegalArgumentException("Invalid road key length");
        var in = ByteBuffer.wrap(bytes);
        var key = switch (in.get()) {
            case 0 -> new RoadAssetKey.Point(id(in));
            case 1 -> new RoadAssetKey.Spatial(new NavigationPageId(in.getLong()), in.getLong());
            case 2 -> new RoadAssetKey.Outgoing(id(in), in.getLong());
            case 3 -> new RoadAssetKey.Destination(destination(in));
            case 4 -> new RoadAssetKey.Approach(id(in), destination(in));
            case 5 -> new RoadAssetKey.Dependencies(in.getLong(), in.getLong());
            case 6 -> new RoadAssetKey.Geometry(in.getLong(), in.getLong());
            case 7 -> new RoadAssetKey.Interior(new NavigationPageId(in.getLong()), in.getLong());
            case 8 -> new RoadAssetKey.Policy(destination(in), in.getLong());
            case 9 -> new RoadAssetKey.Suffix(in.getLong(), in.getLong());
            case 10 -> new RoadAssetKey.EntryJoin(id(in));
            case 11 -> new RoadAssetKey.EntryOrigin(new Vec3(in.getDouble(), in.getDouble(), in.getDouble()), in.getLong());
            case 12 -> new RoadAssetKey.InteriorOrigin(new Vec3(in.getDouble(), in.getDouble(), in.getDouble()));
            default -> throw new IllegalArgumentException("Unknown road index type");
        };
        while (in.hasRemaining()) {
            if (in.get() != 0) throw new IllegalArgumentException("Noncanonical road key");
        }
        return key;
    }

    private static ByteBuffer putId(ByteBuffer out, UUID id) {
        return out.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }

    private static UUID id(ByteBuffer in) { return new UUID(in.getLong(), in.getLong()); }

    private static ByteBuffer putDestination(ByteBuffer out, DestinationKey destination) {
        return out.put(HexFormat.of().parseHex(destination.digest()));
    }

    private static DestinationKey destination(ByteBuffer in) {
        var hash = new byte[32];
        in.get(hash);
        return new DestinationKey(HexFormat.of().formatHex(hash));
    }
}
