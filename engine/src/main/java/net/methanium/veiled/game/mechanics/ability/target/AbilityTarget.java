package net.methanium.veiled.game.mechanics.ability.target;

import java.util.UUID;
import java.util.List;

public sealed interface AbilityTarget permits AbilityTarget.PlayerTarget, AbilityTarget.NoTarget,
        AbilityTarget.PlayerListTarget, AbilityTarget.PlayerRoleGuessTarget, AbilityTarget.GuessListTarget,
        AbilityTarget.TextTarget, AbilityTarget.RoleTarget, AbilityTarget.PlayerDirectionTarget {
    default List<UUID> explicitPlayers() {
        return switch (this) {
            case PlayerTarget target -> List.of(target.playerId());
            case PlayerListTarget target -> target.players().stream().distinct().toList();
            case PlayerRoleGuessTarget target -> List.of(target.player());
            case GuessListTarget target -> target.guesses().stream()
                .map(PlayerRoleGuess::player).distinct().toList();
            case PlayerDirectionTarget target -> List.of(target.playerId());
            case NoTarget ignored -> List.of();
            case TextTarget ignored -> List.of();
            case RoleTarget ignored -> List.of();
        };
    }

    default AbilityTarget replaceSinglePlayer(UUID replacement) {
        if (explicitPlayers().size() != 1) throw new IllegalArgumentException("Target must name exactly one player");
        return switch (this) {
            case PlayerTarget ignored -> new PlayerTarget(replacement);
            case PlayerListTarget target -> new PlayerListTarget(target.players().stream().map(ignored -> replacement).toList());
            case PlayerRoleGuessTarget target -> new PlayerRoleGuessTarget(replacement, target.roleId());
            case PlayerDirectionTarget target -> new PlayerDirectionTarget(replacement, target.direction());
            case GuessListTarget target -> new GuessListTarget(target.guesses().stream()
                .map(guess -> new PlayerRoleGuess(replacement, guess.roleId())).toList());
            default -> throw new IllegalArgumentException("Target has no explicit player");
        };
    }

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
