package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import net.methanium.veiled.map.model.position.PositionRegion;

public record NavigationValidationReceipt(String contentHash, String movementProfile,
        String destinationDigest, String pathDefinitionDigest, String compilationSemantics, String compilationFingerprint,
        int validatorVersion) {
    private static final int CURRENT_VALIDATOR = 4;
    private static final int DESTINATION_DIGEST_VERSION = 3;

    static NavigationValidationReceipt forSource(NavigationMetadata metadata, NavigationValidationInput input) {
        return new NavigationValidationReceipt(metadata.contentHash(), metadata.movementProfile(),
            digestDestinations(input.destinations()), input.pathDigest(), metadata.compilationSemantics(),
            input.compilationFingerprint(), CURRENT_VALIDATOR);
    }

    public static String digestDestinations(List<PositionRegion> destinations) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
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
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (IOException | NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Could not hash navigation destinations", impossible);
        }
    }
}
