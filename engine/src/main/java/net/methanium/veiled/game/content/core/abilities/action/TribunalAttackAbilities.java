package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.domain.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.core.roles.state.SelectedRoleState;
import net.methanium.veiled.game.content.core.roles.policies.BorrowableAbilities;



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
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

public final class TribunalAttackAbilities {
    private TribunalAttackAbilities() {}

    public static TargetSpec tribunalSpec(GameSession session, UUID actor, int selectedRound) {
        var execution = session.ledger().lastSuccessfulExecutionInRound(selectedRound);
        var voters = execution.map(value -> SelectedRoleState.yesVoters(session, value).stream()
            .filter(id -> !id.equals(actor) && PublicInformationDomains.aliveBeforeNight(session, id, selectedRound)).toList()).orElse(List.of());
        return TargetSpec.player(true, false).withExcludedPlayers(voters.isEmpty() ? Set.of() : session.players().stream()
            .map(player -> player.id()).filter(id -> !voters.contains(id)).collect(java.util.stream.Collectors.toSet()));
    }

    public static void register() {
        AbilityBuilders.requiredNightAction("tribunal_kill", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            context -> tribunalSpec(context.session(), context.actor().id(), context.session().round()), AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                if (tribunalSpec(context.session(), intent.actorId(), context.selectedRound()).excludedPlayers().contains(target)) return false;
                out.lethal(new LethalAttempt(intent.actorId(), target, "tribunal_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.requiredNightAction("marionettist_kill", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (AbilityEffect.Resumable) (context, intent, out) -> {
                var session = context.session();
                UUID chosen = intent.target().explicitPlayers().getFirst();
                var decisions = session.ledger().decisionsInContextRound(context.selectedRound());
                var selection = new MarionettistSelection(session, chosen);
                return DomainSearch.visit(decisions.iterator(), fact -> {
                    var decision = fact.value();
                    return ExactWork.completed(decision.actor().equals(chosen) && decision.trigger() == AbilityTrigger.ACTIVE_NIGHT
                        && decision.kind() == AbilityDecisionRecord.DecisionKind.SELECTED && decision.target() != null);
                }, RecordedFact::value, decision -> selection.visit(decision.target())).map(ignored -> {
                    out.lethal(new LethalAttempt(intent.actorId(), selection.victim(), "marionettist_kill",
                        AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    return true;
                });
            });
        SelectedAttackAbilities.registerTyrant();
        AbilityBuilders.eventTrigger("vendetta_retaliation", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerExecuted executed
                && executed.executedRole().archetype() == RoleArchetype.ACCOMPLICE,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var execution = ((GameEvent.PlayerExecuted) context.event()).execution();
                String key = execution.deathBatchId() + ":" + execution.player() + ":" + execution.nominationId();
                if (context.session().selectedRoles().facts(SelectedRoleState.Retaliation.class).stream()
                        .anyMatch(previous -> previous.source().equals(intent.actorId()) && previous.executionId().equals(key))) return true;
                var owner = context.player(intent.actorId());
                out.causalFact(new SelectedRoleState.Retaliation(intent.actorId(), key, SelectedRoleState.yesVoters(context.session(), execution),
                    context.session().round(), new LethalAttempt.SourceRole(owner.role().definition().id(), owner.effectiveTeam(), RoleArchetype.ACCOMPLICE)));
                return true;
            });
    }

    private static final class MarionettistSelection {
        private final GameSession session;
        private final UUID chosen;
        private GamePlayer first;

        MarionettistSelection(GameSession session, UUID chosen) {
            this.session = session;
            this.chosen = chosen;
        }

        ExactWork<Void> visit(AbilityTarget target) {
            return switch (target) {
                case AbilityTarget.PlayerListTarget list -> ExactWork.forEach(list.players(), this::consider);
                case AbilityTarget.GuessListTarget list -> ExactWork.forEach(list.guesses(), guess -> consider(guess.player()));
                default -> ExactWork.forEach(target.explicitPlayers(), this::consider);
            };
        }

        private void consider(UUID id) {
            var player = session.findPlayer(id);
            if (player == null || !player.alive() || chosen.equals(id)) return;
            if (first == null || player.seatIndex() < first.seatIndex()
                    || player.seatIndex() == first.seatIndex() && id.compareTo(first.id()) < 0) {
                first = player;
            }
        }

        UUID victim() { return first == null ? chosen : first.id(); }
    }
}
