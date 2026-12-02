package net.methanium.veiled.game.content.core.abilities.event;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.core.roles.policies.TwinRules;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;
import net.methanium.veiled.game.content.core.CoreStatuses;


import net.methanium.veiled.game.content.core.abilities.information.InvestigationInformationDomains;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.history.query.MatchHistoryQueries;
import net.methanium.veiled.game.history.meeting.VoteAuditResult;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;

public final class TwinAndIdentityAbilities {
    private TwinAndIdentityAbilities() {}

    public static void registerTwinPair() {
        AbilityBuilders.startInfo("twin_pair", DysfunctionPolicy.UNAFFECTED, (context, intent, out) -> {
            var actor = context.player(intent.actorId());
            boolean good = actor.role().definition().id().equals("good_twin");
            var other = context.session().playersBySeat().stream().filter(player -> !player.id().equals(actor.id()) && player.role().definition().id()
                .equals(good ? "evil_twin" : "good_twin")).findFirst().orElseThrow();
            if (good) out.causalFact(new TwinRules.TwinPair(actor.id(), other.id()));
            out.knowledge(new net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant(actor.id(),
                new net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.none(),
                    InformationValue.player(other.id()), "twin_pair", context.session().round(), context.session().phase())));
            return true;
        });
    }

    public static void registerTwinExecution() {
        AbilityBuilders.eventTrigger("good_twin_execution", net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.mechanics.event.GameEvent.PlayerExecuted execution
                && execution.player().equals(owner.id()) && execution.executedRole().roleId().equals("good_twin"),
            net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER,
            DysfunctionPolicy.UNAFFECTED,
            (context, intent, out) -> {
                var execution = ((net.methanium.veiled.game.mechanics.event.GameEvent.PlayerExecuted) context.event()).execution();
                out.executionWin(new net.methanium.veiled.game.mechanics.action.effect.life.ExecutionWinCommitment(intent.actorId(),
                    execution.nominationId(), Integer.MAX_VALUE, net.methanium.veiled.game.content.role.definition.Team.BAD,
                    net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE, "good_twin_executed", "win.veiled.good_twin.executed"));
                return true;
            });
    }

    public static void registerGoonSlot() {
        AbilityBuilders.startInfo("goon_slot", DysfunctionPolicy.UNAFFECTED, (context, intent, out) -> {
            out.knowledge(new net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant(intent.actorId(),
                new net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.none(),
                    InformationValue.archetype(context.player(intent.actorId()).role().definition().rosterArchetype().name()),
                    "goon_slot", context.session().round(), context.session().phase())));
            return true;
        });
    }
}
