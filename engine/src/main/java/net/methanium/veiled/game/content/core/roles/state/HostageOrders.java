package net.methanium.veiled.game.content.core.roles.state;

import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration.Production;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.action.night.NightDeferralService.NightDeferred;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public final class HostageOrders {
    private HostageOrders() {}

    public record HostageOrder(UUID source, UUID target, UUID ability, int round,
            LethalAttempt.SourceRole sourceRole) implements RuleCommitmentFact {
        @Override public java.util.Set<Production> lethalProductions() { return java.util.Set.of(Production.SCHEDULED); }
    }

    public static boolean authorized(GameSession session, net.methanium.veiled.game.participant.player.GamePlayer player) {
        return player.role() != null && player.alive() && player.effectiveTeam() == Team.BAD
            && player.role().definition().archetype() == RoleArchetype.INSTIGATOR
            && session.playersBySeat().stream().filter(candidate -> candidate.alive()
                && candidate.role().definition().archetype() == RoleArchetype.INSTIGATOR).findFirst()
                .map(candidate -> candidate.id().equals(player.id())).orElse(false);
    }

    public static ExactWork<List<AbilityResolution>> postInformation(GameSession session) {
        int round = session.round();
        var orders = session.ledger().factValues(HostageOrder.class);
        if (orders.isEmpty()) return ExactWork.completed(List.of());

        var deferrals = session.ledger().factValues(NightDeferred.class).reversed().iterator();
        var deferred = new boolean[1];
        var results = new SegmentedList.Builder<AbilityResolution>();
        return ExactWork.stepped(() -> {
            if (!deferrals.hasNext()) return true;
            deferred[0] = deferrals.next().round() == round - 1;
            return deferred[0];
        }, () -> deferred[0], "Hostage deferral lookup is incomplete").then(wasDeferred ->
            ExactWork.forEach(orders, order -> {
                if (order.round() != round && (!wasDeferred || order.round() + 1 != round)) return;
                var ability = new AbilityInstance(session.content().ability("hostage_kill"));
                var out = new ResolutionAccumulator();
                out.lethal(new LethalAttempt(order.source(), order.target(), "hostage_kill", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL, order.sourceRole()));
                results.add(new AbilityResolution(ability,
                    new AbilityIntent(order.source(), order.ability(), new AbilityTarget.NoTarget()), out, true));
            })).map(ignored -> results.seal());
    }
}
