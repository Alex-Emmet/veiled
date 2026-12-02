package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.core.roles.state.SelectedRoleState;
import net.methanium.veiled.game.content.core.roles.policies.BorrowableAbilities;

import net.methanium.veiled.game.content.core.abilities.action.SelectedAttackAbilities;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.role.PairedRoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.TeamChangeEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;

import java.util.*;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

public final class RoleControlAbilities {
    private RoleControlAbilities() {}

    public static void register() {
        AbilityBuilders.requiredNightAction("snake_charmer_choose", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                var selected = context.player(target).role().definition();
                if (selected.archetype() == RoleArchetype.INSTIGATOR) out.pairedTransform(new PairedRoleTransformEffect(intent.actorId(),
                    intent.actorId(), context.player(intent.actorId()).role().definition().id(), selected.id(), target, selected.id(), "lunatic", "snake_charmer",
                    context.player(intent.actorId()).roleGeneration(), context.player(target).roleGeneration()));
                return true;
            });
        AbilityBuilders.requiredNightAction("apprentice_choose", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            context -> context.actor().effectiveTeam() == Team.NEUTRAL, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL,
            (context, intent, out) -> {
                Team team = context.player(intent.target().explicitPlayers().getFirst()).effectiveTeam();
                if (team != Team.NEUTRAL) out.changeTeam(new TeamChangeEffect(intent.actorId(), intent.actorId(), team, "apprentice"));
                return true;
            });
        AbilityBuilders.requiredNightAction("misdirector_redirect", TargetRules.exactlyLivingPlayers(2, true), TargetSpec.exactlyPlayers(2, true, true),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                out.causalFact(new SelectedRoleState.Redirect(intent.actorId(), targets.get(0), targets.get(1), context.selectedRound() + 1));
                return true;
            }, net.methanium.veiled.game.knowledge.presentation.RuleConcept.ORDERED_TARGETS);
        AbilityBuilders.requiredNightAction("collector_copy", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                out.causalFact(new SelectedRoleState.Collection(intent.actorId(), intent.target().explicitPlayers().getFirst(),
                    context.selectedRound(), context.session().round(), context.executionId()));
                return true;
            });
        AbilityBuilders.requiredNightAction("vigilant_guard", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                out.causalFact(new SelectedRoleState.Guard(intent.actorId(), intent.target().explicitPlayers().getFirst(),
                    context.session().round(), context.selectedRound(), context.executionId()));
                return true;
            });
    }
}
