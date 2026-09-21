package net.methanium.veiled.server;

import java.util.List;
import java.util.UUID;

public record GameStartCheck(List<UUID> players, List<String> errors) {
    public GameStartCheck {
        players = List.copyOf(players);
        errors = List.copyOf(errors);
    }

    public boolean ready() {
        return errors.isEmpty();
    }
}
