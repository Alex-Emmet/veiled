package net.methanium.veiled.game.content.core.abilities.event;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.win.model.*;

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

public final class DeathChoiceAbilities {
    private DeathChoiceAbilities() {}

    public static void registerFarmer() {
        AbilityBuilders.eventTrigger("farmer_succession", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.death().logicalPhase() == MatchPhase.NIGHT_RESOLUTION,
            OwnerLifePolicy.ON_DEATH_ONLY, 1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var candidates = context.session().playersBySeat().stream().filter(GamePlayer::alive)
                    .filter(player -> !player.id().equals(intent.actorId()) && player.effectiveTeam() == Team.GOOD).toList();
                if (!candidates.isEmpty()) out.transform(new RoleTransformEffect(intent.actorId(),
                    context.session().random().choose(candidates).id(), "farmer"));
                return true;
            });
    }

    public static void registerKlutz() {
        AbilityBuilders.eventTrigger("klutz_choice", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            TargetRules.OTHER_LIVING_PLAYER, TargetSpec.publicPlayer(TargetLifeRequirement.LIVING, false),
            ActionPolicy.triggered(ResolutionStep.DEATH_EFFECTS, OwnerLifePolicy.ON_DEATH_ONLY)
                .withTargetValidation(TargetValidationPolicy.SELECTION_ONLY),
            TriggerInteraction.DEFERRED, PromptVisibility.PRIVATE, ActionVisibility.PUBLIC, ChoiceRequirement.REQUIRED,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, DysfunctionPolicy.NO_EFFECT,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                boolean evil = context.registration().resolve(target).team() == Team.BAD;
                if (evil) out.causalFact(new net.methanium.veiled.game.mechanics.win.model.WinClaim(Team.BAD,
                    net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE, "klutz_chose_evil",
                    "win.veiled.klutz.chose_evil", intent.actorId(), "klutz",
                    net.methanium.veiled.game.history.role.HistoricalIdentity.from(context.session().player(intent.actorId()))));
                return true;
            });
    }
}
