package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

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

public final class HistoryInvestigationAbilities {
    private HistoryInvestigationAbilities() {}

    public static void registerAuditor() {
        AbilityBuilders.requiredNightAction("auditor_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.NOT_FIRST_NIGHT, 1,
            UseResetPolicy.EACH_NIGHT, ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var votes = new MatchHistoryQueries(context.session().ledger()).votesBy(context.selectedRound(), target);
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target),
                    ObservationType.CUSTOM, VoteAuditResult.audit(votes).value(), InformationRecipientPolicy.ALIVE_ONLY,
                    InvestigationInformationDomains.voteAudit(target, context.selectedRound())));
                return true;
            });
    }

    public static void registerApothecary() {
        AbilityBuilders.requiredNightAction("apothecary_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1,
            UseResetPolicy.EACH_NIGHT, ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var victim = context.session().player(target);
                boolean affected = context.session().statuses().find(victim, CoreStatuses.POISONED).isPresent()
                    || context.session().statuses().find(victim, CoreStatuses.DEVOURED).isPresent();
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target),
                    ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(affected), InformationRecipientPolicy.ALIVE_ONLY,
                    InvestigationInformationDomains.apothecary()));
                return true;
            });
    }

    public static void registerInfiltrator() {
        AbilityBuilders.requiredNightAction("infiltrator_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1,
            UseResetPolicy.EACH_NIGHT, ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var players = new MatchHistoryQueries(context.session().ledger())
                    .selectedNightPlayers(context.selectedRound(), target);
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target),
                    ObservationType.CUSTOM, InformationValue.players(players), InformationRecipientPolicy.ALIVE_ONLY,
                    InvestigationInformationDomains.infiltrator(target)));
                return true;
            });
    }
}
