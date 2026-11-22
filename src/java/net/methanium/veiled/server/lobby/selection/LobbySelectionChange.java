package net.methanium.veiled.server.lobby.selection;

import net.methanium.veiled.config.model.LobbyStability;

import java.util.Objects;
import java.util.Optional;
import net.methanium.veiled.server.lobby.LobbyRelease;

public sealed interface LobbySelectionChange {
    record Select(String releaseId, Optional<String> expectedDigest) implements LobbySelectionChange {
        public Select {
            Objects.requireNonNull(expectedDigest);
            if (!LobbyRelease.validId(releaseId) || expectedDigest.filter(hash -> !hash.matches("[a-f0-9]{64}")).isPresent()) {
                throw new IllegalArgumentException("Invalid lobby release identity");
            }
        }

        public Select(String releaseId) {
            this(releaseId, Optional.empty());
        }
    }

    record Disable() implements LobbySelectionChange {}

    record ClearTarget() implements LobbySelectionChange {}

    record UpdateStability(long millis) implements LobbySelectionChange {
        public UpdateStability {
            LobbyStability.require(millis);
        }
    }
}
