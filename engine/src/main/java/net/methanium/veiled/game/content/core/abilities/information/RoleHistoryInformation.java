package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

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

public final class RoleHistoryInformation {
    private RoleHistoryInformation() {}

    public static void register() {
        AbilityBuilders.nightAction("registrar_info", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            context -> context.session().selectedRoles().facts(SelectedRoleState.OncePerMatchUse.class).stream()
                .noneMatch(use -> use.owner().equals(context.actor().id()) && use.abilityId().equals("registrar_info")
                    && !use.instance().equals(context.ability().instanceId())), 1, UseResetPolicy.NEVER, ActionPolicy.lockedInformation(),
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                boolean changed = context.session().ledger().roleChanges().stream().anyMatch(change -> change.player().equals(target)
                    && !change.previousRole().equals(change.newRole()));
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target), ObservationType.BOOLEAN_RESULT,
                    InformationValue.yesNo(changed), InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleans(true, true)));
                return true;
            });
        AbilityBuilders.requiredNightAction("tracker_info", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ActionPolicy.lockedInformation(),
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                int count = (int) context.session().ledger().abilityDecisionsInRound(context.selectedRound()).stream()
                    .filter(decision -> decision.kind() == AbilityDecisionRecord.DecisionKind.SELECTED
                        && decision.trigger() == AbilityTrigger.ACTIVE_NIGHT && !decision.actor().equals(target)
                        && decision.target() != null && decision.target().explicitPlayers().contains(target))
                    .map(AbilityDecisionRecord::actor).distinct().count();
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target), ObservationType.COUNT_RESULT,
                    InformationValue.integer(count), InformationRecipientPolicy.ALIVE_ONLY,
                    InformationDomains.integerRange(0, context.session().players().size() - 1)));
                return true;
            });
        AbilityBuilders.eventTrigger("groundskeeper_info", AbilityTrigger.ON_MORNING, EventRules.ANY,
            OwnerLifePolicy.ALIVE_ONLY, 1, UseResetPolicy.EACH_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                int previousDay = context.session().round() - 1;
                int count = (int) context.session().selectedRoles().facts(net.methanium.veiled.game.history.action.HouseEnteredRecord.class).stream()
                    .filter(entry -> entry.dayRound() == previousDay && entry.owner().equals(intent.actorId())
                        && !entry.visitor().equals(intent.actorId())).map(net.methanium.veiled.game.history.action.HouseEnteredRecord::visitor).distinct().count();
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(), ObservationType.COUNT_RESULT,
                    InformationValue.integer(count), InformationRecipientPolicy.ALIVE_ONLY,
                    InformationDomains.integerRange(0, context.session().players().size() - 1)));
                return true;
            });
    }
}
