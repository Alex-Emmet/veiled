package net.methanium.veiled.server.lobby.content;

public record LobbyContentIssue(Kind kind, String subject) {
    public enum Kind {
        LEGACY_CONTENT_UNVERIFIED, HOST_SNAPSHOT_MISSING, ENTRY_MISSING, ENTRY_CHANGED,
        PROVIDER_CONTRACT, ACOUSTIC_SEMANTICS, NAVIGATION_SEMANTICS
    }
}
