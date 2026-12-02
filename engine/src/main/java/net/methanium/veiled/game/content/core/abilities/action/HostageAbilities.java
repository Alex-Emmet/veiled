package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.roles.state.HostageOrders;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;



import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;

import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;

public final class HostageAbilities {
    private HostageAbilities() {}

    public static void registerHostage() {
        AbilityBuilders.dayAction("hostage_kill", ActionWindow.ANY_TIME, TargetRules.NONE, TargetSpec.none(), context ->
                HostageOrders.authorized(context.session(), context.actor())
                    && context.session().players().stream().anyMatch(player -> player.alive() && player.role().definition().id().equals("hostage"))
                    && (context.session().phase() != net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION
                        || context.session().ledger().timeline().stream().noneMatch(fact -> fact.value() instanceof HostageOrders.HostageOrder order
                            && order.round() == context.session().round())),
            -1, UseResetPolicy.NEVER, ActionVisibility.PRIVATE, (context, intent, out) -> {
                var target = context.session().playersBySeat().stream().filter(player -> player.alive()
                    && player.role().definition().id().equals("hostage")).findFirst().orElseThrow();
                if (context.session().phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION)
                    out.causalFact(new HostageOrders.HostageOrder(intent.actorId(), target.id(), intent.abilityInstanceId(), context.session().round(),
                        new LethalAttempt.SourceRole(context.player(intent.actorId()).role().definition().id(),
                            context.player(intent.actorId()).effectiveTeam(), context.player(intent.actorId()).role().definition().archetype())));
                else out.lethal(new LethalAttempt(intent.actorId(), target.id(), "hostage_kill", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                return true;
            });
    }
}
