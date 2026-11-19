package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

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

public final class MeetingControlAbilities {
    private MeetingControlAbilities() {}

    public static void registerCensor() {
        AbilityBuilders.requiredNightAction("censor_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.INFORMATION_MODIFIERS, (context, intent, out) -> {
                out.causalFact(new net.methanium.veiled.game.mechanics.schedule.ObservationDelay(intent.actorId(),
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId(), context.session().round()));
                return true;
            });
    }

    public static void registerBallotThief() {
        AbilityBuilders.requiredNightAction("ballot_thief_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.CONTROL, (context, intent, out) -> {
                var target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                out.causalFact(new net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule(intent.actorId(), target,
                    "ballot_thief:" + context.executionId(), "ballot_thief_choose",
                    context.session().round() + 1, 20));
                return true;
            });
    }
}
