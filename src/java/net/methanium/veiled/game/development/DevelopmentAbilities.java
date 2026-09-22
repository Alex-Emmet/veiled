package net.methanium.veiled.game.development;

import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.ResolutionTiming;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalKind;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.action.ProtectionEffect;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.action.KnowledgeGrant;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.development.DevelopmentMemoryKeys;
import net.methanium.veiled.game.status.StatusRegistry;

public final class DevelopmentAbilities {
    private static boolean initialized;
    private DevelopmentAbilities() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        AbilityRegistry.register(new AbilityDefinition(
            "test_morning_knowledge", "ability.veiled.test_morning_knowledge", "ability.veiled.test_morning_knowledge.description",
            AbilityTrigger.ON_MORNING, ActionWindow.NONE,
            ResolutionTiming.IMMEDIATE, ResolutionStep.INFORMATION,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_DAY,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH, 1,
            TargetRules.NONE,
            (context, intent, accumulator) -> {
                accumulator.knowledge(new KnowledgeGrant(intent.actorId(), new KnowledgeEntry(
                    ObservationType.PLAYER_TEAM, intent.actorId(),
                    InformationValue.team(context.player(intent.actorId()).role().definition().team().name()), "morning_trigger")));
                return true;
            }
        ));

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
                for (var role : context.session().roleKnowledge().randomAbsentGoodVillagerRoles(
                        context.session().config().instigatorSafeClaimCount(), context.session().random())) {
                    accumulator.knowledge(new KnowledgeGrant(intent.actorId(), new KnowledgeEntry(
                        ObservationType.ROLE_ABSENT, null, InformationValue.role(role.id()), "instigator_starting_information")));
                }
                return true;
            }
        ));

        AbilityRegistry.register(new AbilityDefinition(
            "test_kill", "ability.veiled.test_kill", "ability.veiled.test_kill.description",
            AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT,
            ResolutionTiming.NIGHT_END, ResolutionStep.PROTECTION_AND_LETHAL,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_LOCK, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH, 1,
            TargetRules.OTHER_LIVING_PLAYER,
            (context, intent, accumulator) -> {
                AbilityTarget.PlayerTarget target = (AbilityTarget.PlayerTarget) intent.target();
                accumulator.lethal(new LethalAttempt(intent.actorId(), target.playerId(), "test_kill",
                    LethalKind.BAD_TEAM_NIGHT_KILL));
                return true;
            }
        ));

        AbilityRegistry.register(new AbilityDefinition(
            "test_protect", "ability.veiled.test_protect", "ability.veiled.test_protect.description",
            AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT,
            ResolutionTiming.NIGHT_END, ResolutionStep.PROTECTION_AND_LETHAL,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_LOCK, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH, 1,
            TargetRules.LIVING_PLAYER,
            (context, intent, accumulator) -> {
                AbilityTarget.PlayerTarget target = (AbilityTarget.PlayerTarget) intent.target();
                accumulator.protect(new ProtectionEffect(intent.actorId(), target.playerId(), "test_protect"));
                return true;
            }
        ));

        AbilityRegistry.register(new AbilityDefinition(
            "test_investigate", "ability.veiled.test_investigate", "ability.veiled.test_investigate.description",
            AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT,
            ResolutionTiming.NIGHT_END, ResolutionStep.INFORMATION,
            DeliveryTiming.NEXT_MORNING, ConsumptionTiming.ON_LOCK, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH, 1,
            TargetRules.LIVING_PLAYER,
            (context, intent, accumulator) -> {
                AbilityTarget.PlayerTarget target = (AbilityTarget.PlayerTarget) intent.target();
                accumulator.observe(ObservationRequest.fixed(intent.actorId(), target.playerId(),
                    net.methanium.veiled.game.information.ObservationType.PLAYER_ROLE,
                    InformationValue.role(context.registration().resolve(target.playerId()).roleId()),
                    InformationRecipientPolicy.ALIVE_ONLY));
                return true;
            }
        ));

        AbilityRegistry.register(new AbilityDefinition(
            "test_poison", "ability.veiled.test_poison", "ability.veiled.test_poison.description",
            AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT,
            ResolutionTiming.NIGHT_END, ResolutionStep.INFORMATION_MODIFIERS,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_LOCK, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH, 1,
            TargetRules.LIVING_PLAYER,
            (context, intent, accumulator) -> {
                AbilityTarget.PlayerTarget target = (AbilityTarget.PlayerTarget) intent.target();
                accumulator.status(new StatusApplication(
                    intent.actorId(), target.playerId(), StatusRegistry.POISONED, 1));
                return true;
            }
        ));

    }
}
