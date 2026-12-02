package net.methanium.veiled.map.navigation;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.model.position.PositionRegion;

public record DestinationKey(String digest) {
    public DestinationKey {
        if (!Objects.requireNonNull(digest).matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid physical destination digest");
        }
    }

    public static DestinationKey of(PositionRegion region) {
        return digest(region, null);
    }

    public static DestinationKey authored(PositionRegion region) {
        return digest(region, Objects.requireNonNull(region.objectId()));
    }

    private static DestinationKey digest(PositionRegion region, UUID objectId) {
        var target = Objects.requireNonNull(region).target();
        var hash = PackageHashes.sha256Digest();
        try (var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), hash))) {
            if (objectId == null) {
                output.writeUTF("veiled:physical-destination:v1");
            } else {
                output.writeUTF("veiled:authored-destination:v1");
                output.writeLong(objectId.getMostSignificantBits());
                output.writeLong(objectId.getLeastSignificantBits());
            }
            output.writeDouble(canonicalZero(region.x()));
            output.writeDouble(canonicalZero(region.y()));
            output.writeDouble(canonicalZero(region.z()));
            output.writeDouble(target.horizontalRadius());
            output.writeDouble(target.verticalTolerance());
        } catch (IOException impossible) {
            throw new IllegalStateException("Could not hash physical destination", impossible);
        }
        return new DestinationKey(HexFormat.of().formatHex(hash.digest()));
    }

    private static double canonicalZero(double coordinate) {
        return coordinate == 0.0 ? 0.0 : coordinate;
    }
}
