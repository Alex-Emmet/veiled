package net.methanium.veiled.game.mechanics.ability.target;

import net.methanium.veiled.game.session.state.*;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class TargetSpecValidator {
    private TargetSpecValidator() {}

    public static boolean valid(GameSession session, GamePlayer actor, TargetSpec spec, AbilityTarget target) {
        return valid(new TargetValidationContext(session, actor, null, spec.lifeView()), spec, target);
    }

    public static boolean valid(TargetValidationContext context, TargetSpec spec, AbilityTarget target) {
        if (spec == null || target == null) return false;
        return valid(context, spec, target, spec.excludedPlayers());
    }

    private static boolean valid(TargetValidationContext context, TargetSpec spec, AbilityTarget target, Set<UUID> excluded) {
        return switch (spec.kind()) {
            case NONE -> target instanceof AbilityTarget.NoTarget;
            case PLAYER -> target instanceof AbilityTarget.PlayerTarget player
                && playerAllowed(context, spec, excluded, player.playerId());
            case PLAYER_LIST -> {
                if (!(target instanceof AbilityTarget.PlayerListTarget list)
                        || list.players().size() < spec.minimumPlayers()
                        || list.players().size() > spec.maximumPlayers()
                        || new HashSet<>(list.players()).size() != list.players().size()) {
                    yield false;
                }
                yield list.players().stream().allMatch(id -> playerAllowed(context, spec, excluded, id));
            }
            case PLAYER_ROLE_GUESS -> target instanceof AbilityTarget.PlayerRoleGuessTarget guess
                && playerAllowed(context, spec, excluded, guess.player())
                && roleAllowed(context, spec, guess.roleId());
            case GUESS_LIST -> {
                if (!(target instanceof AbilityTarget.GuessListTarget list)
                        || list.guesses().size() < spec.minimumPlayers()
                        || list.guesses().size() > spec.maximumPlayers()) {
                    yield false;
                }
                Set<UUID> players = new HashSet<>();
                yield list.guesses().stream().allMatch(guess -> players.add(guess.player())
                    && playerAllowed(context, spec, excluded, guess.player())
                    && roleAllowed(context, spec, guess.roleId()));
            }
            case TEXT -> target instanceof AbilityTarget.TextTarget text && text.text() != null;
            case ROLE -> target instanceof AbilityTarget.RoleTarget role && roleAllowed(context, spec, role.roleId());
            case PLAYER_DIRECTION -> target instanceof AbilityTarget.PlayerDirectionTarget choice
                && choice.direction() != null && playerAllowed(context, spec, excluded, choice.playerId());
        };
    }

    static ExactWork<Boolean> beginValidation(TargetValidationContext context, TargetSpec spec, AbilityTarget target) {
        if (spec == null || target == null) return ExactWork.completed(false);
        return switch (spec.kind()) {
            case PLAYER_LIST -> target instanceof AbilityTarget.PlayerListTarget list
                ? beginList(context, spec, list.players(), Function.identity(), ignored -> true) : ExactWork.completed(false);
            case GUESS_LIST -> target instanceof AbilityTarget.GuessListTarget list
                ? beginList(context, spec, list.guesses(), PlayerRoleGuess::player,
                    guess -> roleAllowed(context, spec, guess.roleId())) : ExactWork.completed(false);
            default -> beginExclusions(spec).map(excluded -> valid(context, spec, target, excluded));
        };
    }

    private static ExactWork<Set<UUID>> beginExclusions(TargetSpec spec) {
        return spec.exclusions().isEmpty() ? ExactWork.completed(Set.of()) : spec.beginExcludedPlayers();
    }

    private static <T> ExactWork<Boolean> beginList(TargetValidationContext context, TargetSpec spec, List<T> entries,
            Function<T, UUID> player, Predicate<T> allowedRole) {
        if (entries.size() < spec.minimumPlayers() || entries.size() > spec.maximumPlayers()) return ExactWork.completed(false);
        var seen = new HashSet<UUID>();
        return beginExclusions(spec).then(excluded -> DomainSearch.any(entries.iterator(), entry -> {
            UUID id = player.apply(entry);
            return ExactWork.completed(!seen.add(id) || !playerAllowed(context, spec, excluded, id) || !allowedRole.test(entry));
        })).map(invalid -> !invalid);
    }

    private static boolean playerAllowed(TargetValidationContext context, TargetSpec spec, Set<UUID> excluded, UUID playerId) {
        var player = context.session().findPlayer(playerId);
        return player != null
            && spec.life().allows(context.alive(playerId))
            && !excluded.contains(playerId)
            && (spec.allowSelf() || !context.actor().id().equals(playerId));
    }

    private static boolean roleAllowed(TargetValidationContext context, TargetSpec spec, String roleId) {
        return roleId != null && context.session().publicReachableRoleIds().contains(roleId)
            && (spec.allowedRoleIds() == null || spec.allowedRoleIds().contains(roleId));
    }
}
