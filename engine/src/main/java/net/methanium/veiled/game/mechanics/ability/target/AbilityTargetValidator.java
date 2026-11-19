package net.methanium.veiled.game.mechanics.ability.target;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class AbilityTargetValidator {
    private AbilityTargetValidator() {}

    public static boolean valid(GameSession session, GamePlayer actor, AbilityInstance ability,
            TargetSpec spec, AbilityTarget target) {
        TargetValidationContext context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        return TargetSpecValidator.valid(context, spec, target)
            && ability.definition().targetRule().valid(context, target);
    }

    public static boolean validAtResolution(GameSession session, GamePlayer actor, AbilityInstance ability,
            TargetSpec spec, AbilityTarget target, int selectedRound) {
        var context = new TargetValidationContext(session, actor, ability, spec.lifeView(),
            TargetCheckStage.RESOLUTION, selectedRound);
        return TargetSpecValidator.valid(context, spec, target)
            && ability.definition().targetRule().valid(context, target);
    }

    public static boolean hasLegalTarget(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        return switch (spec.kind()) {
            case NONE -> valid(session, actor, ability, spec, new AbilityTarget.NoTarget());
            case PLAYER -> session.playersBySeat().stream().anyMatch(player ->
                valid(session, actor, ability, spec, new AbilityTarget.PlayerTarget(player.id())));
            case PLAYER_LIST -> ability.definition().targetRule() instanceof PlayerListAvailabilityRule rule
                ? rule.hasLegalTargetList(session, actor, ability, spec)
                : hasLegalPlayerList(session, actor, ability, spec,
                    legalPlayerCandidates(session, actor, ability, spec), 0, new java.util.ArrayList<>(), new int[1]);
            case PLAYER_ROLE_GUESS -> session.playersBySeat().stream().anyMatch(player ->
                session.possibleRoleIds().stream().anyMatch(roleId -> valid(session, actor, ability, spec,
                    new AbilityTarget.PlayerRoleGuessTarget(player.id(), roleId))));
            default -> true;
        };
    }

    private static java.util.List<java.util.UUID> legalPlayerCandidates(GameSession session, GamePlayer actor,
            AbilityInstance ability, TargetSpec spec) {
        var context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        var singlePlayerSpec = new TargetSpec(spec.kind(), 0, 1, spec.life(), spec.allowSelf(), spec.lifeView(), spec.exclusions());
        return session.playersBySeat().stream().map(GamePlayer::id)
            .filter(id -> TargetSpecValidator.valid(context, singlePlayerSpec,
                new AbilityTarget.PlayerListTarget(java.util.List.of(id))))
            .toList();
    }

    private static boolean hasLegalPlayerList(GameSession session, GamePlayer actor, AbilityInstance ability,
            TargetSpec spec, java.util.List<java.util.UUID> candidates, int offset, java.util.List<java.util.UUID> chosen,
            int[] visits) {
        if (++visits[0] > 10_000) return false;
        if (chosen.size() > spec.maximumPlayers()
                || candidates.size() - offset < spec.minimumPlayers() - chosen.size()) return false;
        if (chosen.size() >= spec.minimumPlayers()
                && valid(session, actor, ability, spec, new AbilityTarget.PlayerListTarget(chosen))) return true;
        if (chosen.size() == spec.maximumPlayers()) return false;
        for (int index = offset; index < candidates.size(); index++) {
            chosen.add(candidates.get(index));
            if (hasLegalPlayerList(session, actor, ability, spec, candidates, index + 1, chosen, visits)) return true;
            chosen.removeLast();
        }
        return false;
    }
}
