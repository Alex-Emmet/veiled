package net.methanium.veiled.server.lobby;

import net.methanium.veiled.config.model.LobbyStability;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.server.lobby.selection.LobbySelectionDocument;
import net.methanium.veiled.server.lobby.selection.LobbySelectionStore;

public record PublicLobbyConfig(boolean enabled, String release, long stabilityMillis,
        Optional<LobbyReleaseIdentity> pinnedIdentity,
        Optional<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> selectionDocument) {
    public PublicLobbyConfig {
        Objects.requireNonNull(pinnedIdentity);
        Objects.requireNonNull(selectionDocument);
        if (release == null || !release.isEmpty() && !LobbyRelease.validId(release) || enabled && release.isEmpty()
                || pinnedIdentity.filter(identity -> !identity.releaseId().equals(release)).isPresent()) {
            throw new IllegalArgumentException("Invalid lobby release ID");
        }
        LobbyStability.require(stabilityMillis);
    }

    public PublicLobbyConfig(boolean enabled, String release, long stabilityMillis) {
        this(enabled, release, stabilityMillis, Optional.empty());
    }

    public PublicLobbyConfig(boolean enabled, String release, long stabilityMillis, Optional<LobbyReleaseIdentity> pinnedIdentity) {
        this(enabled, release, stabilityMillis, pinnedIdentity, Optional.empty());
    }

    public PublicLobbyConfig(boolean enabled, String release) {
        this(enabled, release, LobbyStability.DEFAULT_MILLIS);
    }

    public static PublicLobbyConfig load(Path path) {
        try {
            return new LobbySelectionStore(path).readConfig();
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read public lobby selection beside " + path, failure);
        }
    }

    public static PublicLobbyConfig load(Path path, LobbyReleaseStore releases) throws IOException {
        return new LobbySelectionStore(path).loadOrImport(releases);
    }
}
