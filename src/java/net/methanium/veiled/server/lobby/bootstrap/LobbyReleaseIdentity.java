package net.methanium.veiled.server.lobby.bootstrap;

public record LobbyReleaseIdentity(String releaseId, String templateId, long metadataRevision,
        long artifactRevision, String releaseManifestSha256) {
    public LobbyReleaseIdentity {
        if (releaseId == null || !releaseId.matches("[a-z0-9][a-z0-9._-]*")
                || templateId == null || templateId.isBlank() || !templateId.matches("[a-zA-Z0-9_.:/-]+")
                || metadataRevision <= 0 || artifactRevision <= 0
                || !PrimaryLobbyFiles.isDigest(releaseManifestSha256)) {
            throw new IllegalArgumentException("Invalid lobby release identity");
        }
    }
}
