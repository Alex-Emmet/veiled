package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.session.state.*;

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

public final class ExorcistAbilities {
    private ExorcistAbilities() {}

    public static void registerExorcist() {
        AbilityBuilders.requiredNightAction("exorcist_choose", (context, target) ->
                TargetRules.LIVING_PLAYER.valid(context, target) && previousExorcistTarget(context.session(), context.actor().id(), context.ability())
                    .map(previous -> !previous.equals(((AbilityTarget.PlayerTarget) target).playerId())).orElse(true),
            TargetSpec.player(TargetLifeRequirement.LIVING, true), ExorcistAbilities::exorcistTargetSpec,
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ActionPolicy.deferred(ResolutionStep.CONTROL)
                .withPendingDeathPolicy(PendingActionDeathPolicy.CANCEL_ON_DEATH),
            (context, intent, out) -> {
                UUID targetId = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (context.registration().resolve(targetId).archetype() != RoleArchetype.INSTIGATOR) return true;
                GamePlayer target = context.session().player(targetId);
                if (target.role().definition().archetype() != RoleArchetype.INSTIGATOR) return true;
                Set<UUID> instances = target.abilities().stream()
                    .filter(ability -> ability.definition().trigger() == AbilityTrigger.ACTIVE_NIGHT)
                    .map(AbilityInstance::instanceId).collect(java.util.stream.Collectors.toUnmodifiableSet());
                if (!instances.isEmpty()) out.suppress(new AbilitySuppression(targetId, target.roleGeneration(),
                    AbilitySuppressionKind.ACTIVE_NIGHT, StatusExpiry.START_OF_MORNING, instances));
                return true;
            });
    }

    private static Optional<UUID> previousExorcistTarget(GameSession session, UUID actor, AbilityInstance ability) {
        return session.ledger().selectedAbilityDecision(session.round() - 1, actor, ability.instanceId())
            .flatMap(record -> record.target() instanceof AbilityTarget.PlayerTarget target
                ? Optional.of(target.playerId()) : Optional.empty());
    }

    private static TargetSpec exorcistTargetSpec(TargetSpecContext context) {
        return TargetSpec.player(TargetLifeRequirement.LIVING, true).withExclusions(
            previousExorcistTarget(context.session(), context.actor().id(), context.ability())
                .map(previous -> List.of(new TargetExclusion(previous, "tooltip.veiled.target.exorcist_previous")))
                .orElseGet(List::of));
    }
}
