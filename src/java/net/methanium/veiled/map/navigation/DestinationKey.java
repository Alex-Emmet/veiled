package net.methanium.veiled.map.navigation;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.util.HexFormat;
import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.model.position.PositionRegion;

public record DestinationKey(String digest) {
    public DestinationKey {
        if (!Objects.requireNonNull(digest).matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid physical destination digest");
        }
    }

    public static DestinationKey of(PositionRegion region) {
        var target = Objects.requireNonNull(region).target();
        var hash = PackageHashes.sha256Digest();
        try (var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), hash))) {
            output.writeUTF("veiled:physical-destination:v1");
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
