package net.methanium.veiled.command;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class AdminTargetParser {
    private AdminTargetParser() {}
    public static AbilityTarget parse(TargetInputKind kind, String raw, Function<String, UUID> participant) {
        String value = raw.trim();
        return switch (kind) {
            case NONE -> {
                if (!value.equalsIgnoreCase("none")) throw invalid();
                yield new AbilityTarget.NoTarget();
            }
            case PLAYER -> new AbilityTarget.PlayerTarget(participant.apply(nonempty(value)));
            case PLAYER_LIST -> new AbilityTarget.PlayerListTarget(values(value).stream().map(participant).toList());
            case ROLE -> new AbilityTarget.RoleTarget(nonempty(value));
            case PLAYER_ROLE_GUESS -> {
                var pair = pair(value);
                yield new AbilityTarget.PlayerRoleGuessTarget(participant.apply(pair[0]), pair[1]);
            }
            case GUESS_LIST -> new AbilityTarget.GuessListTarget(values(value).stream().map(item -> {
                var pair = pair(item);
                return new PlayerRoleGuess(participant.apply(pair[0]), pair[1]);
            }).toList());
            case PLAYER_DIRECTION -> {
                var pair = pair(value);
                var direction = switch (pair[1].toLowerCase(Locale.ROOT)) {
                    case "clockwise" -> SeatDirection.CLOCKWISE;
                    case "counterclockwise" -> SeatDirection.COUNTERCLOCKWISE;
                    default -> throw invalid();
                };
                yield new AbilityTarget.PlayerDirectionTarget(participant.apply(pair[0]), direction);
            }
            case TEXT -> new AbilityTarget.TextTarget(raw);
        };
    }
    private static List<String> values(String value) {
        if (value.equalsIgnoreCase("none")) return List.of();
        return Arrays.stream(value.split(",", -1)).map(String::trim).map(AdminTargetParser::nonempty).toList();
    }
    private static String[] pair(String value) {
        var parts = value.split("=", -1);
        if (parts.length != 2) throw invalid();
        return new String[] { nonempty(parts[0].trim()), nonempty(parts[1].trim()) };
    }
    private static String nonempty(String value) {
        if (value.isEmpty()) throw invalid();
        return value;
    }
    private static GameRuleException invalid() { return new GameRuleException("INVALID_ADMIN_TARGET"); }
}
