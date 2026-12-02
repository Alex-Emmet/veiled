package net.methanium.veiled.game.fixtures;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class RoleAbilityTestSupport {
    private RoleAbilityTestSupport() {}

    public static AbilityResolution resolve(GameSession session, GamePlayer actor, String abilityId,
            AbilityTarget target, GameEvent event) {
        var ability = new AbilityInstance(AbilityRegistry.get(abilityId));
        PlayerTestAccess.addAbility(actor, ability);
        var intent = new AbilityIntent(actor.id(), ability.instanceId(), target);
        var effects = new ResolutionAccumulator();
        boolean successful = ability.definition().effect().resolve(
            new ResolutionContext(session, ability, event, net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(actor)), intent, effects);
        return new AbilityResolution(ability, intent, effects, successful);
    }
    public static java.util.List<String> exclusions(GameSession session, GamePlayer actor, AbilityInstance ability, GamePlayer target) {
        return ability.definition().effectiveTargetSpec(
            new net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext(session, actor, ability)).exclusions().stream()
            .filter(exclusion -> exclusion.player().equals(target.id()))
            .map(exclusion -> exclusion.reasonTranslationKey()).toList();
    }

    public static AbilityDefinition postLethalEvent(String id, AbilityTrigger trigger, AbilityEffect effect) {
        return new AbilityDefinition(id, "test", "test", trigger, ActionWindow.NONE, ResolutionTiming.IMMEDIATE,
            ResolutionStep.POST_LETHAL, DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER,
            OwnerLifePolicy.ALIVE_OR_DEAD, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, 1, TargetRules.NONE, effect);
    }

}
