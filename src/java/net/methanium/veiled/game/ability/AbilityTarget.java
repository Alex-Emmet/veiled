package net.methanium.veiled.game.ability;

import java.util.UUID;
import java.util.List;

public sealed interface AbilityTarget {
    record PlayerTarget(UUID playerId)
        implements AbilityTarget {}

    record NoTarget()
        implements AbilityTarget {}

    record PlayerListTarget(List<UUID> players) implements AbilityTarget {
        public PlayerListTarget { players = List.copyOf(players); }
    }

    record PlayerRoleGuessTarget(UUID player, String roleId) implements AbilityTarget {}

    record GuessListTarget(List<PlayerRoleGuess> guesses) implements AbilityTarget {
        public GuessListTarget { guesses = List.copyOf(guesses); }
    }

    record TextTarget(String text) implements AbilityTarget {}
}
