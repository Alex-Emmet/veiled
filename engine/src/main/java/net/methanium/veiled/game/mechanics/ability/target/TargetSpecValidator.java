package net.methanium.veiled.game.mechanics.ability.target;

import net.methanium.veiled.game.session.state.*;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class TargetSpecValidator {
    private TargetSpecValidator() {}

    public static boolean valid(GameSession session, GamePlayer actor, TargetSpec spec, AbilityTarget target) {
        return valid(new TargetValidationContext(session, actor, null, spec.lifeView()), spec, target);
    }

    public static boolean valid(TargetValidationContext context, TargetSpec spec, AbilityTarget target) {
        if (spec == null || target == null) return false;
        return switch (spec.kind()) {
            case NONE -> target instanceof AbilityTarget.NoTarget;
            case PLAYER -> target instanceof AbilityTarget.PlayerTarget player
                && playerAllowed(context, spec, player.playerId());
            case PLAYER_LIST -> {
                if (!(target instanceof AbilityTarget.PlayerListTarget list)
                        || list.players().size() < spec.minimumPlayers()
                        || list.players().size() > spec.maximumPlayers()
                        || new HashSet<>(list.players()).size() != list.players().size()) {
                    yield false;
                }
                yield list.players().stream().allMatch(id -> playerAllowed(context, spec, id));
            }
            case PLAYER_ROLE_GUESS -> target instanceof AbilityTarget.PlayerRoleGuessTarget guess
                && playerAllowed(context, spec, guess.player())
                && roleAllowed(context, spec, guess.roleId());
            case GUESS_LIST -> {
                if (!(target instanceof AbilityTarget.GuessListTarget list)
                        || list.guesses().size() < spec.minimumPlayers()
                        || list.guesses().size() > spec.maximumPlayers()) {
                    yield false;
                }
                Set<UUID> players = new HashSet<>();
                yield list.guesses().stream().allMatch(guess -> players.add(guess.player())
                    && playerAllowed(context, spec, guess.player())
                    && roleAllowed(context, spec, guess.roleId()));
            }
            case TEXT -> target instanceof AbilityTarget.TextTarget text && text.text() != null;
            case ROLE -> target instanceof AbilityTarget.RoleTarget role && roleAllowed(context, spec, role.roleId());
            case PLAYER_DIRECTION -> target instanceof AbilityTarget.PlayerDirectionTarget choice
                && choice.direction() != null && playerAllowed(context, spec, choice.playerId());
        };
    }

    private static boolean playerAllowed(TargetValidationContext context, TargetSpec spec, UUID playerId) {
        var player = context.session().findPlayer(playerId);
        return player != null
            && spec.life().allows(context.alive(playerId))
            && !spec.excludedPlayers().contains(playerId)
            && (spec.allowSelf() || !context.actor().id().equals(playerId));
    }

    private static boolean roleAllowed(TargetValidationContext context, TargetSpec spec, String roleId) {
        return roleId != null && context.session().publicReachableRoleIds().contains(roleId)
            && (spec.allowedRoleIds() == null || spec.allowedRoleIds().contains(roleId));
    }
}
