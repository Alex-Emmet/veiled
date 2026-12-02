package net.methanium.veiled.map.navigation;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;

public final class PathDefinitionDigest {
    private PathDefinitionDigest() {}

    public static String of(PathNetworkDefinition network) {
        var hash = PackageHashes.sha256Digest();
        hash.update("veiled-path-definition-v1".getBytes(StandardCharsets.US_ASCII));
        hash.update(ByteBuffer.allocate(8).putInt(network.points().size()).putInt(network.links().size()).flip());
        var record = ByteBuffer.allocate(49);
        for (var point : network.points()) {
            putId(record.clear(), point.id());
            record.putDouble(point.x()).putDouble(point.y()).putDouble(point.z());
            hash.update(record.flip());
        }
        for (var link : network.links()) {
            putId(record.clear(), link.id());
            putId(record, link.fromId());
            putId(record, link.toId());
            record.put((byte) (link.direction() == PathLink.Direction.BOTH ? 2 : 1));
            hash.update(record.flip());
        }
        if (!network.destinationBindings().isEmpty()) {
            boolean stable = network.destinationBindings().stream().anyMatch(binding -> binding.objectId() != null);
            hash.update((stable ? "veiled-path-destination-bindings-v2" : "veiled-path-destination-bindings-v1")
                .getBytes(StandardCharsets.US_ASCII));
            hash.update(record.clear().putInt(network.destinationBindings().size()).flip());
            for (var binding : network.destinationBindings()) {
                if (stable) {
                    var identity = binding.objectId();
                    hash.update((byte) (identity == null ? 0 : 1));
                    if (identity != null) {
                        putId(record.clear(), identity);
                        hash.update(record.flip());
                    }
                }
                if (binding.objectId() == null) hash.update(HexFormat.of().parseHex(binding.destination().digest()));
                hash.update(record.clear().putInt(binding.pointIds().size()).flip());
                for (UUID pointId : binding.pointIds()) {
                    putId(record.clear(), pointId);
                    hash.update(record.flip());
                }
            }
        }
        return HexFormat.of().formatHex(hash.digest());
    }

    private static void putId(ByteBuffer output, UUID id) {
        output.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }
}
