package net.methanium.veiled.game.mechanics.action.night;

import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.action.ActionEngine;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

final class NightCompletion {
    private final GameSession session;
    private final BiFunction<GamePlayer, AbilityInstance, NightDecisionState> decision;

    NightCompletion(GameSession session, BiFunction<GamePlayer, AbilityInstance, NightDecisionState> decision) {
        this.session = session;
        this.decision = decision;
    }

    boolean complete(GamePlayer player) {
        return player.abilities().stream().noneMatch(ability -> decision.apply(player, ability) == NightDecisionState.UNRESOLVED)
            && session.collectiveNightActions().nightComplete(player.id());
    }

    boolean allComplete() { return session.players().stream().allMatch(this::complete); }

    List<AbilityInstance> unresolved(GamePlayer player, ChoiceRequirement requirement) {
        return player.abilities().stream()
            .filter(ability -> decision.apply(player, ability) == NightDecisionState.UNRESOLVED)
            .filter(ability -> ability.definition().choiceRequirement() == requirement).toList();
    }

    List<ActionEngine.NightBlocker> blockers() {
        return session.players().stream().filter(player -> !complete(player)).map(player -> new ActionEngine.NightBlocker(
            player.id(), player.connected(),
            java.util.stream.Stream.concat(
                unresolved(player, ChoiceRequirement.REQUIRED).stream().map(ability -> ability.definition().id()),
                session.collectiveNightActions().unresolvedRequiredIds(player.id()).stream().map(UUID::toString))
                .sorted().toList(),
            unresolved(player, ChoiceRequirement.OPTIONAL).stream().map(ability -> ability.definition().id()).sorted().toList()
        )).toList();
    }
}
