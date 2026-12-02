package net.methanium.veiled.game.content.core.abilities.event;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.win.model.*;


import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;
import net.methanium.veiled.game.content.core.CoreStatuses;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.effect.life.ScheduledLethalCommitment;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionWinCommitment;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionPardonCommitment;
import net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public final class ExecutionDeathAbilities {
    private ExecutionDeathAbilities() {}

    public static void registerMourner() {
        AbilityBuilders.eventTrigger("mourner_poison", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerExecuted executed
                && executed.execution().executedRole() != null
                && executed.execution().executedRole().archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (AbilityEffect.Resumable) (context, intent, out) -> {
                var expiry = new StatusLifetime.EndOfDay(context.session().round() + 1);
                return ExactWork.forEach(context.session().playersBySeat(), player -> {
                    if (player.alive() && !player.id().equals(intent.actorId()))
                        out.status(new StatusApplication(intent.actorId(), player.id(), CoreStatuses.POISONED, 1, expiry));
                }).map(ignored -> true);
            });
    }

    public static void registerBeloved() {
        AbilityBuilders.eventTrigger("beloved_poison", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            OwnerLifePolicy.ON_DEATH_ONLY, -1, UseResetPolicy.NEVER, (AbilityEffect.Resumable) (context, intent, out) -> {
                var session = context.session();
                var expiry = new StatusLifetime.EndOfDay(session.round() + 1);
                return ExactWork.sequence(session.playersBySeat(), player ->
                    ExactWork.completed(player.alive() ? player.id() : null)).map(living -> {
                        if (!living.isEmpty()) out.status(new StatusApplication(intent.actorId(),
                            session.random().choose(living), CoreStatuses.POISONED, 1, expiry));
                        return true;
                    });
            });
    }

    public static void registerFearmonger() {
        AbilityBuilders.eventTrigger("fearmonger_bind_nomination", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominator().equals(owner.id())
                && session.statuses().find(session.player(nomination.nominee()), CoreStatuses.FEARMONGER_MARK, owner.id()).isPresent(),
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER,
            net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.NO_EFFECT, (context, intent, out) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                out.executionWin(new ExecutionWinCommitment(nomination.nominee(), nomination.nominationId(),
                    context.session().round(), Team.BAD, net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE,
                    "fearmonger_execution", "win.veiled.fearmonger.execution"));
                return true;
            });
    }

    public static void registerGoblin() {
        AbilityBuilders.eventTrigger("goblin_activate", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominee().equals(owner.id()), TargetRules.NONE, TargetSpec.none(),
            OwnerLifePolicy.ALIVE_ONLY, net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction.PROMPTED,
            net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility.PRIVATE,
            net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility.PRIVATE,
            net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement.OPTIONAL,
            net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.NO_EFFECT, (context, intent, out) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                out.executionWin(new ExecutionWinCommitment(intent.actorId(), nomination.nominationId(),
                    context.session().round(), Team.BAD, net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE,
                    "goblin_execution", "win.veiled.goblin.execution"));
                return true;
            });
    }
}
