package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;

import net.methanium.veiled.game.content.core.abilities.action.InstigatorAttackAbilities;

import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.DemagogueProgress;
import net.methanium.veiled.game.content.core.roles.state.HitmanContract;
import net.methanium.veiled.game.content.core.roles.state.ScytheRoute;

import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetExclusion;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.memory.MatchMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PlayerNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;

public final class ProvocateurInformation {
    private ProvocateurInformation() {}

    private record ProvocateurYesVoter(
            UUID voterId,
            net.methanium.veiled.game.history.information.RegistrationSnapshot registration) {}

    public static void registerProvocateur() {
        AbilityBuilders.eventTrigger("provocateur_registration_report", AbilityTrigger.ON_MORNING,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.mechanics.event.GameEvent.MorningStarted morning
                && owner.alive() && !qualifyingProvocateurNominations(session, owner.id(), morning.round() - 1).isEmpty(),
            net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER,
            net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                int reportRound = context.session().round() - 1;
                for (var report : provocateurYesVoters(
                        context.session(), intent.actorId(), reportRound,
                        qualifyingProvocateurNominations(context.session(), intent.actorId(), reportRound))) {
                    effects.observe(net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.modifiable(intent.actorId(),
                        net.methanium.veiled.game.knowledge.information.value.InformationSubject.of(report.voterId()),
                        net.methanium.veiled.game.knowledge.information.delivery.ObservationType.PLAYER_ROLE,
                        net.methanium.veiled.game.knowledge.information.value.InformationValue.role(report.registration().roleId()),
                        net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy.ALIVE_ONLY,
                        roleInformationDomain()));
                }
                return true;
            });
        AbilityBuilders.eventTrigger("provocateur_copy_report", AbilityTrigger.ON_MORNING,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.mechanics.event.GameEvent.MorningStarted morning
                && owner.alive() && session.matchParameters().roleRules().get(
                    net.methanium.veiled.config.role.CoreRoleRuleSettings.PROVOCATEUR_COPIES_NIGHT_INFORMATION)
                && !qualifyingProvocateurNominations(session, owner.id(), morning.round() - 1).isEmpty(),
            net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER,
            net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                int reportRound = context.session().round() - 1;
                for (var report : provocateurYesVoters(
                        context.session(), intent.actorId(), reportRound,
                        qualifyingProvocateurNominations(context.session(), intent.actorId(), reportRound))) {
                    var voter = context.session().player(report.voterId());
                    var copiedInformation = voter.knowledge().entries().stream()
                        .filter(entry -> copyableProvocateurInformation(entry, reportRound))
                        .toList();
                    for (var delivered : copiedInformation) {
                        var packet = new net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue(
                            report.voterId(), delivered.type(), delivered.subject(), delivered.value(), delivered.source());
                        var truth = net.methanium.veiled.game.knowledge.information.value.InformationValue.receivedInformation(packet);
                        effects.observe(net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.modifiable(intent.actorId(),
                            net.methanium.veiled.game.knowledge.information.value.InformationSubject.of(report.voterId()),
                            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.CUSTOM, truth,
                            net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy.ALIVE_ONLY,
                            receivedInformationDomain(report.voterId(), delivered)));
                    }
                }
                return true;
            });
    }

    private static List<ProvocateurYesVoter> provocateurYesVoters(
            net.methanium.veiled.game.session.state.GameSession session,
            UUID provocateurId,
            int round,
            Set<Long> nominationIds) {
        Map<UUID, ProvocateurYesVoter> byVoter = new LinkedHashMap<>();
        Map<UUID, Long> latestVoteNomination = new LinkedHashMap<>();
        for (var vote : session.ledger().votes()) {
            if (vote.round() != round || !nominationIds.contains(vote.nominationId())) continue;
            if (vote.lockedIntent() != net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent.YES) continue;

            var registration = vote.observerRegistrations().stream()
                .filter(snapshot -> snapshot.observer().equals(provocateurId))
                .map(net.methanium.veiled.game.history.information.ObserverRegistrationSnapshot::registration)
                .findFirst().orElse(null);
            if (registration == null) continue;

            long priorNomination = latestVoteNomination.getOrDefault(vote.voter(), Long.MIN_VALUE);
            if (vote.nominationId() <= priorNomination) continue;
            latestVoteNomination.put(vote.voter(), vote.nominationId());
            byVoter.put(vote.voter(), new ProvocateurYesVoter(vote.voter(), registration));
        }
        return List.copyOf(byVoter.values());
    }

    private static Set<Long> qualifyingProvocateurNominations(
            net.methanium.veiled.game.session.state.GameSession session, UUID provocateur, int round) {
        return session.ledger().nominations().stream()
            .filter(nomination -> nomination.round() == round)
            .filter(nomination -> nomination.nominee().equals(provocateur))
            .filter(nomination -> !session.ledger().diedAfter(provocateur, nomination.tick()))
            .map(net.methanium.veiled.game.history.meeting.NominationRecord::nominationId)
            .collect(Collectors.toUnmodifiableSet());
    }

    private static boolean copyableProvocateurInformation(
            net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry entry, int reportRound) {
        return entry.round() == reportRound
            && entry.phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION
            && entry.value().type()
                != net.methanium.veiled.game.knowledge.information.value.InformationValueType.RECEIVED_INFORMATION;
    }

    private static net.methanium.veiled.game.knowledge.information.domain.InformationDomain roleInformationDomain() {
        return (session, request) -> net.methanium.veiled.game.knowledge.information.domain.InformationDomains.includingTruth(
            net.methanium.veiled.game.knowledge.information.domain.InformationDomains.publicRole(
                role -> session.possibleRoleIds().contains(role.id()))).candidates(session, request);
    }

    private static net.methanium.veiled.game.knowledge.information.domain.InformationDomain receivedInformationDomain(
            UUID originalRecipient, net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry original) {
        return (session, request) -> {
            var values = new LinkedHashSet<net.methanium.veiled.game.knowledge.information.value.InformationValue>();
            for (var candidate : original.plausibleValues()) {
                if (candidate.type() == net.methanium.veiled.game.knowledge.information.value.InformationValueType.RECEIVED_INFORMATION) continue;
                values.add(net.methanium.veiled.game.knowledge.information.value.InformationValue.receivedInformation(
                    new net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue(originalRecipient,
                        original.type(), original.subject(), candidate, original.source())));
            }
            values.add(request.mechanicalValue());
            return java.util.List.copyOf(values);
        };
    }
}
