package net.methanium.veiled.server.lobby;

public record LobbyReleaseIdentity(String releaseId, String templateId, long metadataRevision,
        long artifactRevision, String releaseManifestSha256) {
    public LobbyReleaseIdentity {
        if (!LobbyRelease.validId(releaseId)
                || templateId == null || templateId.isBlank() || !templateId.matches("[a-zA-Z0-9_.:/-]+")
                || metadataRevision <= 0 || artifactRevision <= 0
                || (releaseManifestSha256 == null || !releaseManifestSha256.matches("[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("Invalid lobby release identity");
        }
    }
}
