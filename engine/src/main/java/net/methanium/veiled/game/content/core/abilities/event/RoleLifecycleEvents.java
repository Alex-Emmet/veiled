package net.methanium.veiled.game.content.core.abilities.event;

import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.session.state.*;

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

public final class RoleLifecycleEvents {
    private RoleLifecycleEvents() {}

    public record PariahNominated(UUID owner, int round) implements RuleCommitmentFact {}
    public record HeirInherited(UUID owner) implements RuleCommitmentFact {}

    public static void register() {
        AbilityBuilders.eventTrigger("heir_patron", AbilityTrigger.START_OF_GAME, EventRules.ANY,
            TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false), OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.PROMPTED,
            PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, ChoiceRequirement.REQUIRED, PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP,
            DysfunctionPolicy.UNAFFECTED, (context, intent, out) -> {
                if (context.session().selectedRoles().facts(SelectedRoleState.Patron.class).stream().anyMatch(patron -> patron.heir().equals(intent.actorId()))) return false;
                out.causalFact(new SelectedRoleState.Patron(intent.actorId(), intent.target().explicitPlayers().getFirst()));
                return true;
            });
        AbilityBuilders.eventTrigger("heir_inherit", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied died
                && session.selectedRoles().facts(HeirInherited.class).stream().noneMatch(inherited -> inherited.owner().equals(owner.id()))
                && session.selectedRoles().facts(SelectedRoleState.Patron.class).stream()
                    .anyMatch(patron -> patron.heir().equals(owner.id()) && patron.patron().equals(died.player())),
            OwnerLifePolicy.ALIVE_OR_DEAD, 1, UseResetPolicy.NEVER, DysfunctionPolicy.UNAFFECTED, (context, intent, out) -> {
                Team team = ((GameEvent.PlayerDied) context.event()).victimRole().team();
                if (team != Team.NEUTRAL) out.changeTeam(new TeamChangeEffect(intent.actorId(), intent.actorId(), team, "heir"));
                out.causalFact(new HeirInherited(intent.actorId()));
                return true;
            });
        AbilityBuilders.eventTrigger("pariah_nomination", AbilityTrigger.ON_NOMINATION, EventRules.OWNER_NOMINATED,
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var marker = new PariahNominated(intent.actorId(), context.session().round());
                if (context.session().selectedRoles().facts(PariahNominated.class).contains(marker)) return true;
                var owner = context.player(intent.actorId());
                var neighbours = java.util.stream.Stream.of(context.session().seats().previousAlive(owner), context.session().seats().nextAlive(owner))
                    .filter(player -> player.alive() && !player.id().equals(owner.id())).distinct().toList();
                for (var player : neighbours) out.status(new StatusApplication(owner.id(), player.id(), CoreStatuses.POISONED, 1,
                    new StatusLifetime.EndOfDay(context.session().round() + 1)));
                out.causalFact(marker);
                return true;
            });
        AbilityBuilders.eventTrigger("grudge_nomination", AbilityTrigger.ON_NOMINATION, EventRules.OWNER_NOMINATED,
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                UUID nominator = ((GameEvent.PlayerNominated) context.event()).nominator();
                if (context.registration().resolve(nominator).archetype() == RoleArchetype.VILLAGER)
                    out.causalFact(new SelectedRoleState.Suppression(intent.actorId(), nominator, context.session().round()));
                return true;
            });
        AbilityBuilders.eventTrigger("councillor_veto", AbilityTrigger.ON_EXECUTION_BOARD_FINALIZED,
            (session, owner, ability, event) -> event instanceof GameEvent.ExecutionBoardFinalized finalized
                && finalized.councillor().equals(owner.id()) && !session.meeting().boardOccupants().isEmpty()
                && session.selectedRoles().facts(SelectedRoleState.BoardVeto.class).stream().noneMatch(veto -> veto.councillor().equals(owner.id())),
            (context, target) -> TargetRules.LIVING_PLAYER.valid(context, target) && context.session().meeting().boardOccupants().contains(((AbilityTarget.PlayerTarget) target).playerId()),
            TargetSpec.player(true, true), context -> TargetSpec.player(true, true).withExcludedPlayers(context.session().players().stream()
                .map(player -> player.id()).filter(id -> !context.session().meeting().boardOccupants().contains(id)).collect(java.util.stream.Collectors.toSet())),
            OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.PROMPTED, PromptVisibility.PRIVATE,
            ActionVisibility.PUBLIC, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                var entry = context.session().meeting().boardEntry(target);
                if (entry == null) return false;
                out.veto(new net.methanium.veiled.game.mechanics.action.effect.meeting.BoardVetoEffect(intent.actorId(), target, entry.nominationId(),
                    net.methanium.veiled.game.history.role.HistoricalIdentity.from(context.session().player(intent.actorId())),
                    net.methanium.veiled.game.history.role.HistoricalIdentity.from(context.session().player(target))));
                out.publicNotice(new PublicNoticeEffect("public.veiled.councillor.title", "public.veiled.councillor.veto", context.session().playerName(target)));
                return true;
            });
        AbilityBuilders.eventTrigger("grave_robber_choose", AbilityTrigger.ON_MEETING_END,
            (session, owner, ability, event) -> !copyVictims(session).isEmpty()
                && session.selectedRoles().facts(SelectedRoleState.Borrow.class).stream().noneMatch(grant -> grant.owner().equals(owner.id())),
            (context, target) -> target instanceof AbilityTarget.PlayerTarget player && copyVictims(context.session()).contains(player.playerId()),
            TargetSpec.player(false, false), context -> TargetSpec.player(false, false).withExcludedPlayers(context.session().players().stream()
                .map(player -> player.id()).filter(id -> !copyVictims(context.session()).contains(id)).collect(java.util.stream.Collectors.toSet())),
            OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.PROMPTED, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            (context, intent, out) -> {
                var execution = context.session().ledger().executions().stream().filter(value -> value.died()
                    && value.round() == context.session().round() && value.player().equals(intent.target().explicitPlayers().getFirst())).findFirst().orElseThrow();
                String roleId = execution.executedRole().roleId();
                String copied = context.session().content().role(roleId).abilityIds().stream().filter(BorrowableAbilities.IDS::contains).sorted().findFirst().orElseThrow();
                out.borrow(new net.methanium.veiled.game.mechanics.action.effect.role.BorrowAbilityEffect(intent.actorId(), roleId, copied, context.session().round()));
                return true;
            });
    }

    public static List<UUID> copyVictims(GameSession session) {
        return session.ledger().executions().stream().filter(execution -> execution.died() && execution.round() == session.round()
            && execution.executedRole().archetype() == RoleArchetype.VILLAGER
            && session.content().role(execution.executedRole().roleId()).abilityIds().stream().anyMatch(BorrowableAbilities.IDS::contains))
            .map(execution -> execution.player()).distinct().toList();
    }
}
