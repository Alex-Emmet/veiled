package net.methanium.veiled.game.content.core.abilities.event;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;
import net.methanium.veiled.game.content.core.abilities.policy.CoreActionPolicies;

import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.availability.AbilitySuppression;
import net.methanium.veiled.game.mechanics.ability.availability.AbilitySuppressionKind;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetExclusion;
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;
import net.methanium.veiled.game.mechanics.action.effect.life.ReviveEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.outcome.WinSuppressionRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.status.StatusExpiry;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;

public final class MastermindEvents {
    private MastermindEvents() {}

    public static void register() {
        AbilityBuilders.eventTrigger("mastermind_activate", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerExecuted executed
                && owner.alive() && owner.role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty()
                && executed.execution().executedRole().archetype() == RoleArchetype.INSTIGATOR
                && session.winConditions().evaluateIgnoringSuppressions(Set.of("mastermind_hold"))
                    .filter(outcome -> outcome.winningTeam() == Team.GOOD)
                    .filter(outcome -> outcome.ruleId().equals(StandardWinRules.GOOD_NO_INSTIGATOR_ID)).isPresent(),
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var execution = ((GameEvent.PlayerExecuted) context.event()).execution();
                out.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND, context.session().round()));
                out.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.MASTERMIND_TRIGGER_EXECUTION, execution.deathBatchId()));
                suppressionFact(context, intent, out, WinSuppressionRecord.State.ACTIVATED, execution.deathBatchId());
                return true;
            });
        AbilityBuilders.eventTrigger("mastermind_followup_execution", AbilityTrigger.ON_EXECUTION, EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var activated = context.player(intent.actorId()).role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND);
                if (activated.isPresent() && context.session().round() == activated.get() + 1)
                    out.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED, true));
                return true;
            });
        AbilityBuilders.eventTrigger("mastermind_clear", AbilityTrigger.ON_MEETING_END, EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var memory = context.player(intent.actorId()).role().memory();
                var activated = memory.get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND);
                if (activated.isPresent() && context.session().round() == activated.get() + 1
                        && !memory.getOrDefault(CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED, false)) {
                    suppressionFact(context, intent, out, WinSuppressionRecord.State.CLEARED,
                        memory.get(CoreMemoryKeys.MASTERMIND_TRIGGER_EXECUTION).orElse(null));
                    out.roleMemory(new RoleMemoryEffect.Remove(intent.actorId(), CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND));
                    out.roleMemory(new RoleMemoryEffect.Remove(intent.actorId(), CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED));
                    out.roleMemory(new RoleMemoryEffect.Remove(intent.actorId(), CoreMemoryKeys.MASTERMIND_TRIGGER_EXECUTION));
                }
                return true;
            });
    }

    private static void suppressionFact(ResolutionContext context, AbilityIntent intent, ResolutionAccumulator out,
            WinSuppressionRecord.State state, Long batch) {
        out.causalFact(new WinSuppressionRecord(context.session().round(), intent.actorId(), "mastermind", "mastermind_hold",
            Set.of(StandardWinRules.GOOD_NO_INSTIGATOR_ID), state, batch));
    }
}
