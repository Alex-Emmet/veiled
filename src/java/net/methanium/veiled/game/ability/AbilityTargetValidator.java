package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public final class AbilityTargetValidator {
    private AbilityTargetValidator() {}

    public static boolean valid(GameSession session, GamePlayer actor, AbilityInstance ability,
            TargetSpec spec, AbilityTarget target) {
        TargetValidationContext context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        return TargetSpecValidator.valid(context, spec, target)
            && ability.definition().targetRule().valid(context, target);
    }

    public static boolean hasLegalTarget(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        return switch (spec.kind()) {
            case NONE -> valid(session, actor, ability, spec, new AbilityTarget.NoTarget());
            case PLAYER -> session.playersBySeat().stream().anyMatch(player ->
                valid(session, actor, ability, spec, new AbilityTarget.PlayerTarget(player.id())));
            case PLAYER_LIST -> hasLegalPlayerList(session, actor, ability, spec,
                session.playersBySeat().stream().map(GamePlayer::id).toList(), 0, new java.util.ArrayList<>());
            case PLAYER_ROLE_GUESS -> session.playersBySeat().stream().anyMatch(player ->
                session.possibleRoleIds().stream().anyMatch(roleId -> valid(session, actor, ability, spec,
                    new AbilityTarget.PlayerRoleGuessTarget(player.id(), roleId))));
            default -> true;
        };
    }

    private static boolean hasLegalPlayerList(GameSession session, GamePlayer actor, AbilityInstance ability,
            TargetSpec spec, java.util.List<java.util.UUID> candidates, int offset, java.util.List<java.util.UUID> chosen) {
        if (chosen.size() >= spec.minimumPlayers()
                && valid(session, actor, ability, spec, new AbilityTarget.PlayerListTarget(chosen))) return true;
        if (chosen.size() == spec.maximumPlayers()) return false;
        for (int index = offset; index < candidates.size(); index++) {
            chosen.add(candidates.get(index));
            if (hasLegalPlayerList(session, actor, ability, spec, candidates, index + 1, chosen)) return true;
            chosen.removeLast();
        }
        return false;
    }
}
