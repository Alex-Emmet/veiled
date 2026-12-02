package net.methanium.veiled.game.history.action;

import java.util.Set;
import java.util.UUID;

public record PublicActionMarker(String presentationId, Set<UUID> players) {
    public PublicActionMarker {
        players = Set.copyOf(players);
    }
}
