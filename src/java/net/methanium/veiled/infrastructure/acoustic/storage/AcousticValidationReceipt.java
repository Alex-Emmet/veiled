package net.methanium.veiled.infrastructure.acoustic.storage;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;

import java.util.UUID;

public record AcousticValidationReceipt(Binding binding, int format, String semantics, long encodedBytes, String sha256,
        boolean requiresNavigation, boolean requiresMatchTemplate) {
    public record Binding(UUID publicationId, String templateId, long mapRevision, long artifactRevision, String inputDigest,
            boolean navigationRequired, boolean matchTemplateRequired) {}

    public void requireBinding(Binding expected) {
        if (!expected.equals(binding) || !PagedAcousticFile.supports(format)
                || !AcousticTopologyCodec.SEMANTICS.equals(semantics) || encodedBytes <= 0
                || sha256 == null || !sha256.matches("[a-f0-9]{64}")
                || expected.navigationRequired() && !requiresNavigation
                || expected.matchTemplateRequired() && !requiresMatchTemplate) {
            throw new IllegalStateException("Acoustic validation receipt does not match the publication");
        }
    }
}
