package net.methanium.veiled.infrastructure.navigation.storage;

public record NavigationMetadata(long artifactRevision, String contentHash, long encodedBytes) {
    public NavigationMetadata {
        if (artifactRevision < 0 || encodedBytes <= 0 || !contentHash.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid navigation metadata");
    }
}
