package net.methanium.veiled.server.lobby.selection;

import net.methanium.veiled.config.model.LobbyStability;

import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;

public record LobbySelectionDocument(int schema, UUID commitId, long revision, boolean enabled,
        Optional<Target> target, long stabilityMillis, Optional<String> legacySourceSha256) {
    public static final int SCHEMA = 1;

    public sealed interface Target {
        String releaseId();

        record Pinned(LobbyReleaseIdentity identity) implements Target {
            public Pinned { Objects.requireNonNull(identity); }
            @Override public String releaseId() { return identity.releaseId(); }
        }

        record LegacyId(String releaseId) implements Target {
            public LegacyId {
                if (!LobbyRelease.validId(releaseId)) throw new IllegalArgumentException("Invalid legacy lobby release ID");
            }
        }
    }

    public LobbySelectionDocument {
        Objects.requireNonNull(commitId);
        Objects.requireNonNull(target);
        Objects.requireNonNull(legacySourceSha256);
        LobbyStability.require(stabilityMillis);
        if (schema != SCHEMA || revision < 0 || enabled && target.isEmpty()
                || legacySourceSha256.filter(hash -> !hash.matches("[a-f0-9]{64}")).isPresent()) {
            throw new IllegalArgumentException("Invalid lobby selection document");
        }
    }

    public PublicLobbyConfig config() {
        return new PublicLobbyConfig(enabled, target.map(Target::releaseId).orElse(""), stabilityMillis,
            target.filter(Target.Pinned.class::isInstance).map(Target.Pinned.class::cast).map(Target.Pinned::identity));
    }
}
