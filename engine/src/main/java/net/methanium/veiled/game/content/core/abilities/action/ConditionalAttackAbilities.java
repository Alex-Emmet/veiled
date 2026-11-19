package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;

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

public final class ConditionalAttackAbilities {
    private ConditionalAttackAbilities() {}

    public static void registerReaper() {
        AbilityBuilders.requiredNightAction("reaper_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            context -> context.session().round() > 0 && !context.session().ledger().hadSuccessfulExecution(context.session().round()),
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                out.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "reaper_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.nightlyEvent("reaper_execution_attack", net.methanium.veiled.game.mechanics.ability.event.EventRules.ANY,
            ResolutionStep.PROTECTION_AND_LETHAL, net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY,
            context -> context.session().round() > 0 && context.session().ledger().hadSuccessfulExecution(context.session().round()),
            (context, intent, out) -> {
                var execution = context.session().ledger().lastSuccessfulExecutionInRound(context.selectedRound()).orElseThrow();
                var target = context.session().playersBySeat().stream()
                    .filter(player -> player.alive() && !player.id().equals(intent.actorId()))
                    .filter(player -> !player.id().equals(execution.player()))
                    .filter(player -> player.effectiveTeam() == net.methanium.veiled.game.content.role.definition.Team.GOOD)
                    .min(java.util.Comparator.comparingInt(player -> context.session().seats()
                        .clockwiseDistance(execution.player(), player.id())));
                target.ifPresent(player -> out.lethal(new LethalAttempt(intent.actorId(), player.id(),
                    "reaper_execution_attack", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL)));
                return true;
            });
    }

    public static void registerHeadsman() {
        AbilityBuilders.requiredNightAction("headsman_kill", TargetRules.LIVING_PLAYER,
            TargetSpec.player(true, true), AbilityAvailability.NOT_FIRST_NIGHT, 1,
            UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                boolean nominated = new MatchHistoryQueries(context.session().ledger())
                    .wasNominated(context.selectedRound(), target);
                out.lethal(new LethalAttempt(intent.actorId(), target, "headsman_kill",
                    AttackKind.DEMON_NIGHT_KILL, nominated ? LethalPolicy.UNSTOPPABLE : LethalPolicy.NORMAL));
                return true;
            });
    }
}
