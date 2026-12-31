package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.util.HexFormat;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionFile;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository.Compatibility;

public record NavigationValidationReceipt(String contentHash, PinnedNavigationIdentity identity) {
    private static final String VALIDATOR = "veiled-navigation-11";
    private static final int DESTINATION_DIGEST_VERSION = 3;

    public static Compatibility publicationCompatibility(NavigationValidationInput input) {
        return publicationCompatibility(PinnedNavigationIdentity.legacy(input));
    }

    public static Compatibility publicationCompatibility(PinnedNavigationIdentity identity) {
        var dependencies = PublicationReceiptBinding.digest(DirectionFile.MOVEMENT_PROFILE, identity.destinationDigest(),
            identity.pathDigest(), identity.compilationFingerprint());
        return new Compatibility(DirectionFile.FORMAT_VERSION, DirectionFile.SEMANTICS, dependencies, VALIDATOR);
    }

    public static String digestDestinations(List<PositionRegion> destinations) {
        var hash = PackageHashes.sha256Digest();
        try (var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), hash))) {
            output.writeInt(DESTINATION_DIGEST_VERSION);
            for (var destination : destinations) {
                if (destination == null) continue;
                var target = destination.target();
                output.writeDouble(destination.x());
                output.writeDouble(destination.y());
                output.writeDouble(destination.z());
                output.writeDouble(target.horizontalRadius());
                output.writeDouble(target.verticalTolerance());
            }
        } catch (IOException impossible) {
            throw new IllegalStateException("Could not hash navigation destinations", impossible);
        }
        return HexFormat.of().formatHex(hash.digest());
    }
}
