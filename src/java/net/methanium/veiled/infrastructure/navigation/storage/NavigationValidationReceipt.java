package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository.Compatibility;

public record NavigationValidationReceipt(String contentHash, String movementProfile,
        String destinationDigest, String pathDefinitionDigest, String compilationSemantics, String compilationFingerprint,
        int validatorVersion) {
    private static final int HISTORICAL_VALIDATOR = 4;
    private static final int STABLE_DESTINATION_VALIDATOR = 5;
    private static final int DESTINATION_HINTS_VALIDATOR = 6;
    private static final int CORRIDOR_PROOF_VALIDATOR = 7;
    private static final int NODE_GATE_PROOF_VALIDATOR = 8;
    private static final int CORRIDOR_ENVELOPE_VALIDATOR = 9;
    private static final int INDEXED_NAVIGATION_VALIDATOR = 10;
    private static final int DESTINATION_DIGEST_VERSION = 3;

    static NavigationValidationReceipt forSource(NavigationMetadata metadata, NavigationValidationInput input) {
        return forSource(metadata, PinnedNavigationIdentity.legacy(input, metadata.formatVersion()));
    }

    static NavigationValidationReceipt forSource(NavigationMetadata metadata, PinnedNavigationIdentity identity) {
        return new NavigationValidationReceipt(metadata.contentHash(), metadata.movementProfile(),
            identity.destinationDigest(), identity.pathDigest(), metadata.compilationSemantics(),
            identity.compilationFingerprint(), validatorVersion(metadata.formatVersion()));
    }

    public static Compatibility publicationCompatibility(int format, String movementProfile, NavigationValidationInput input) {
        return publicationCompatibility(format, movementProfile, digestDestinations(input.destinations()), input.pathDigest(),
            input.compilationFingerprint(), validatorVersion(format));
    }

    public static Compatibility publicationCompatibility(int format, String movementProfile, PinnedNavigationIdentity input) {
        return publicationCompatibility(format, movementProfile, input.destinationDigest(), input.pathDigest(),
            input.compilationFingerprint(), validatorVersion(format));
    }

    Compatibility publicationCompatibility(int format) {
        return publicationCompatibility(format, movementProfile, destinationDigest, pathDefinitionDigest, compilationFingerprint,
            validatorVersion);
    }

    private static int validatorVersion(int format) {
        return switch (format) {
            case PagedNavigationFile.CORRIDOR_PROOF_FORMAT -> CORRIDOR_PROOF_VALIDATOR;
            case PagedNavigationFile.NODE_GATE_PROOF_FORMAT -> NODE_GATE_PROOF_VALIDATOR;
            case PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT -> CORRIDOR_ENVELOPE_VALIDATOR;
            case PagedNavigationFile.ALL_APPROACHES_FORMAT, PagedNavigationFile.INDEXED_CORRIDOR_ENVELOPE_FORMAT ->
                INDEXED_NAVIGATION_VALIDATOR;
            case PagedNavigationFile.DESTINATION_HINTS_FORMAT, PagedNavigationFile.ROUTING_HIERARCHY_FORMAT,
                PagedNavigationFile.CROSSING_HIERARCHY_FORMAT, PagedNavigationFile.FORMAT_VERSION -> DESTINATION_HINTS_VALIDATOR;
            case PagedNavigationFile.STABLE_DESTINATION_FORMAT -> STABLE_DESTINATION_VALIDATOR;
            default -> HISTORICAL_VALIDATOR;
        };
    }

    private static Compatibility publicationCompatibility(int format, String movementProfile, String destinationDigest,
            String pathDigest, String compilationFingerprint, int validatorVersion) {
        var dependencies = PublicationReceiptBinding.digest(movementProfile, destinationDigest, pathDigest, compilationFingerprint);
        return new Compatibility(format, NavigationMetadata.compilationSemantics(format), dependencies,
            "veiled-navigation-" + validatorVersion);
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
