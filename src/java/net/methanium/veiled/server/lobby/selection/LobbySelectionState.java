package net.methanium.veiled.server.lobby.selection;

import net.methanium.veiled.config.model.LobbyStability;

import java.util.Objects;
import java.util.Optional;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;
import net.methanium.veiled.server.lobby.selection.LobbySelectionDocument.Target;

public record LobbySelectionState(boolean enabled, Optional<Target> target, long stabilityMillis) {
    public LobbySelectionState {
        Objects.requireNonNull(target);
        if (enabled && target.isEmpty()) throw new IllegalArgumentException("Enabled deployment needs a target");
        LobbyStability.require(stabilityMillis);
    }

    public static LobbySelectionState from(PublicLobbyConfig config) {
        if (config.selectionDocument().isPresent()) {
            var current = config.selectionDocument().orElseThrow().value();
            return new LobbySelectionState(current.enabled(), current.target(), current.stabilityMillis());
        }

        Optional<Target> target = config.pinnedIdentity().map(Target.Pinned::new);
        if (target.isEmpty() && !config.release().isEmpty()) target = Optional.of(new Target.LegacyId(config.release()));
        return new LobbySelectionState(config.enabled(), target, config.stabilityMillis());
    }

    public LobbySelectionState apply(LobbySelectionChange change, Optional<LobbyReleaseIdentity> verified) {
        return switch (change) {
            case LobbySelectionChange.Select select -> {
                var identity = verified.orElseThrow();
                if (!select.releaseId().equals(identity.releaseId())
                        || select.expectedDigest().filter(digest -> !digest.equals(identity.releaseManifestSha256())).isPresent()) {
                    throw new IllegalArgumentException("Verified release differs from the requested identity");
                }
                yield new LobbySelectionState(true, Optional.of(new Target.Pinned(identity)), stabilityMillis);
            }
            case LobbySelectionChange.Disable ignored -> new LobbySelectionState(false, target, stabilityMillis);
            case LobbySelectionChange.ClearTarget ignored -> new LobbySelectionState(false, Optional.empty(), stabilityMillis);
            case LobbySelectionChange.UpdateStability update -> new LobbySelectionState(enabled, target, update.millis());
        };
    }
}
