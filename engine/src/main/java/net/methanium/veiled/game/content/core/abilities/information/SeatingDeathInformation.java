package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;
import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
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

public final class SeatingDeathInformation {
    private SeatingDeathInformation() {}

    private record SentinelNoAttributableAttacker(UUID victim) implements PassiveEvidenceFact {}

    public static void register() {
        AbilityBuilders.requiredNightAction("sentinel_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                var target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var deaths = context.session().ledger().deathsTonight(context.session().round()).stream()
                    .filter(death -> death.victim().equals(target)
                        && death.cause() != net.methanium.veiled.game.mechanics.death.model.DeathCause.EXECUTION).toList();
                if (deaths.isEmpty()) return true;
                var sources = deaths.stream()
                    .flatMap(death -> death.sources().stream()).filter(source -> source.actor() != null)
                    .sorted(java.util.Comparator.comparingInt(source -> context.session().player(source.actor()).seatIndex()))
                    .toList();
                if (sources.isEmpty()) {
                    out.causalFact(new SentinelNoAttributableAttacker(target));
                    return true;
                }
                UUID responsible = sources.getFirst().actor();
                var others = context.session().playersBySeat().stream().map(player -> player.id())
                    .filter(id -> !id.equals(responsible)).toList();
                var names = new java.util.ArrayList<UUID>();
                names.add(responsible);
                if (!others.isEmpty()) names.add(context.session().random().choose(others));
                var result = context.session().random().shuffled(names);
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target),
                    ObservationType.CUSTOM, InformationValue.players(result), InformationRecipientPolicy.ALIVE_ONLY,
                    net.methanium.veiled.game.knowledge.information.domain.InformationDomains.playerList(names.size(), player -> true)));
                return true;
            });
        AbilityBuilders.nightAction("cartographer_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER,
            ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                var endpoints = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                int distance = context.session().seats().clockwiseDistance(endpoints.get(0), endpoints.get(1));
                var between = context.session().playersBySeat().stream().filter(player -> player.alive())
                    .filter(player -> {
                        int offset = context.session().seats().clockwiseDistance(endpoints.get(0), player.id());
                        return offset > 0 && offset < distance;
                    }).toList();
                int evil = (int) between.stream().filter(player -> context.registration().resolve(player.id()).team()
                    == net.methanium.veiled.game.content.role.definition.Team.BAD).count();
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.players(endpoints),
                    ObservationType.COUNT_RESULT, InformationValue.integer(evil), InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.knowledge.information.domain.RegistrationCountDomains.evilPlayers(intent.actorId(),
                        between.stream().map(player -> player.id()).toList())));
                return true;
            });
    }
}
