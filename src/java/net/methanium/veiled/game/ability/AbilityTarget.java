package net.methanium.veiled.game.ability;

import java.util.UUID;
import java.util.List;

public sealed interface AbilityTarget permits AbilityTarget.PlayerTarget, AbilityTarget.NoTarget,
        AbilityTarget.PlayerListTarget, AbilityTarget.PlayerRoleGuessTarget, AbilityTarget.GuessListTarget,
        AbilityTarget.TextTarget, AbilityTarget.RoleTarget, AbilityTarget.PlayerDirectionTarget {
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

    record RoleTarget(String roleId) implements AbilityTarget {}

    record PlayerDirectionTarget(UUID playerId, SeatDirection direction) implements AbilityTarget {}
}
