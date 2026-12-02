package net.methanium.veiled.game.development;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalKind;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.development.DevelopmentMemoryKeys;
import net.methanium.veiled.game.mechanics.status.StatusRegistry;

public final class DevelopmentAbilities {
    private static boolean initialized;
    private DevelopmentAbilities() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        AbilityRegistry.register(new AbilityDefinition(
            "test_set_vote_target", "ability.veiled.test_set_vote_target", "ability.veiled.test_set_vote_target.description",
            AbilityTrigger.ACTIVE_DAY, ActionWindow.FREE_DAY,
            ResolutionTiming.IMMEDIATE, ResolutionStep.CONTROL,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_DAY,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH, 1,
            TargetRules.OTHER_LIVING_PLAYER,
            (context, intent, accumulator) -> {
                var target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                context.player(intent.actorId()).role().memory().set(DevelopmentMemoryKeys.VOTE_TARGET, target);
                return true;
            }
        ));

        AbilityRegistry.register(new AbilityDefinition(
            "test_start_claims", "ability.veiled.test_start_claims", "ability.veiled.test_start_claims.description",
            AbilityTrigger.START_OF_GAME, ActionWindow.NONE,
            ResolutionTiming.IMMEDIATE, ResolutionStep.DEATH_EFFECTS,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH, 1,
            TargetRules.NONE,
            (context, intent, accumulator) -> {
                for (var role : context.session().roleKnowledge().randomSafeClaimRoles(
                        net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT,
                        context.session().random())) {
                    accumulator.knowledge(new KnowledgeGrant(intent.actorId(), new KnowledgeEntry(
                        ObservationType.ROLE_ABSENT, null, InformationValue.role(role.id()), "instigator_starting_information")));
                }
                return true;
            }
        ));

        AbilityRegistry.register(nightAbility("test_kill", ResolutionStep.PROTECTION_AND_LETHAL, TargetRules.OTHER_LIVING_PLAYER,
            (context, intent, accumulator) -> {
                AbilityTarget.PlayerTarget target = (AbilityTarget.PlayerTarget) intent.target();
                accumulator.lethal(new LethalAttempt(intent.actorId(), target.playerId(), "test_kill",
                    LethalKind.BAD_TEAM_NIGHT_KILL));
                return true;
            }
        ));

        AbilityRegistry.register(nightAbility("test_poison", ResolutionStep.INFORMATION_MODIFIERS, TargetRules.LIVING_PLAYER,
            (context, intent, accumulator) -> {
                AbilityTarget.PlayerTarget target = (AbilityTarget.PlayerTarget) intent.target();
                accumulator.status(new StatusApplication(
                    intent.actorId(), target.playerId(), StatusRegistry.POISONED, 1));
                return true;
            }
        ));

    }
    private static AbilityDefinition nightAbility(String id, ResolutionStep step,
            net.methanium.veiled.game.mechanics.ability.target.TargetRule rule,
            net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect effect) {
        return new AbilityDefinition(id, "ability.veiled." + id, "ability.veiled." + id + ".description",
            AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, ResolutionTiming.NIGHT_END, step,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_LOCK, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH, 1, rule, effect);
    }

}
