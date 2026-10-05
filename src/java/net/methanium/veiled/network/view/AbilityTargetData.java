package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.PlayerRoleGuess;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.server.GameRuleException;

public record AbilityTargetData(
    TargetInputKind kind,
    List<UUID> players,
    String roleId,
    List<PlayerRoleGuess> guesses,
    String text
) {
    public AbilityTargetData {
        players = players == null ? List.of() : List.copyOf(players);
        guesses = guesses == null ? List.of() : List.copyOf(guesses);
    }

    public static AbilityTargetData none() {
        return new AbilityTargetData(TargetInputKind.NONE, List.of(), null, List.of(), null);
    }

    public static AbilityTargetData player(UUID player) {
        return new AbilityTargetData(TargetInputKind.PLAYER, List.of(player), null, List.of(), null);
    }

    public static AbilityTargetData players(List<UUID> players) {
        return new AbilityTargetData(TargetInputKind.PLAYER_LIST, players, null, List.of(), null);
    }

    public static AbilityTargetData from(AbilityTarget target) {
        return switch (target) {
            case AbilityTarget.NoTarget ignored -> none();
            case AbilityTarget.PlayerTarget value -> player(value.playerId());
            case AbilityTarget.PlayerListTarget value -> players(value.players());
            case AbilityTarget.PlayerRoleGuessTarget value -> new AbilityTargetData(
                TargetInputKind.PLAYER_ROLE_GUESS, List.of(value.player()), value.roleId(), List.of(), null);
            case AbilityTarget.GuessListTarget value -> new AbilityTargetData(
                TargetInputKind.GUESS_LIST, List.of(), null, value.guesses(), null);
            case AbilityTarget.TextTarget value -> new AbilityTargetData(
                TargetInputKind.TEXT, List.of(), null, List.of(), value.text());
            case AbilityTarget.RoleTarget value -> new AbilityTargetData(
                TargetInputKind.ROLE, List.of(), value.roleId(), List.of(), null);
            case AbilityTarget.PlayerDirectionTarget value -> new AbilityTargetData(
                TargetInputKind.PLAYER_DIRECTION, List.of(value.playerId()), value.direction().name(), List.of(), null);
        };
    }

    public AbilityTarget toDomain() {
        if (kind == null) throw new GameRuleException("INVALID_TARGET");
        return switch (kind) {
            case NONE -> new AbilityTarget.NoTarget();
            case PLAYER -> {
                if (players.size() != 1) throw new GameRuleException("INVALID_TARGET");
                yield new AbilityTarget.PlayerTarget(players.getFirst());
            }
            case PLAYER_LIST -> new AbilityTarget.PlayerListTarget(players);
            case PLAYER_ROLE_GUESS -> {
                if (players.size() != 1 || roleId == null) throw new GameRuleException("INVALID_TARGET");
                yield new AbilityTarget.PlayerRoleGuessTarget(players.getFirst(), roleId);
            }
            case GUESS_LIST -> new AbilityTarget.GuessListTarget(guesses);
            case TEXT -> {
                if (text == null) throw new GameRuleException("INVALID_TARGET");
                yield new AbilityTarget.TextTarget(text);
            }
            case ROLE -> {
                if (roleId == null) throw new GameRuleException("INVALID_TARGET");
                yield new AbilityTarget.RoleTarget(roleId);
            }
            case PLAYER_DIRECTION -> {
                if (players.size() != 1 || roleId == null) throw new GameRuleException("INVALID_TARGET");
                try {
                    yield new AbilityTarget.PlayerDirectionTarget(players.getFirst(),
                        net.methanium.veiled.game.ability.SeatDirection.valueOf(roleId));
                } catch (IllegalArgumentException exception) {
                    throw new GameRuleException("INVALID_TARGET");
                }
            }
        };
    }
}
