package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.history.query.MatchHistoryQueries;
import net.methanium.veiled.game.history.meeting.VoteAuditResult;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.content.role.synergy.RoleCapabilities;
import net.methanium.veiled.game.content.role.synergy.RoleCapability;

public final class InvestigationInformationDomains {
    private InvestigationInformationDomains() {}

    public static InformationDomain voteAudit(UUID target, int round) {
        return (session, request) -> {
            var votes = new MatchHistoryQueries(session.ledger()).votesBy(round, target);
            if (votes.isEmpty()) return List.of(VoteAuditResult.NO_VOTES.value());
            var values = new LinkedHashSet<InformationValue>();
            values.add(request.mechanicalValue());
            boolean shownYes = votes.stream().anyMatch(vote -> vote.lockedIntent() == VoteIntent.YES);
            boolean roleModifier = new PublicWorldQuery(session, request.observer())
                .roleBeforeNight(target, role -> !role.voteModifiers().isEmpty()).possible();
            boolean exhausted = votes.stream().anyMatch(vote -> !vote.aliveAtLock() && !vote.baseYes()
                && vote.lockedIntent() == VoteIntent.YES);
            // No Votes is impossible once a vote fact exists, even when every shown vote is NO.
            if (roleModifier || exhausted) values.add(VoteAuditResult.DIFFERED.value());
            if (!exhausted && (shownYes || !roleModifier)) values.add(VoteAuditResult.MATCHED.value());
            return List.copyOf(values);
        };
    }

    public static InformationDomain apothecary() {
        return (session, request) -> {
            var values = new LinkedHashSet<InformationValue>();
            values.add(request.mechanicalValue());
            values.add(InformationValue.yesNo(false));
            boolean producer = new PublicWorldQuery(session, request.observer())
                .somePlayer(session.playersBySeat().stream().map(player -> player.id()).toList(),
                    role -> RoleCapabilities.has(role, session.content(), RoleCapability.APPLIES_POISONED)
                        || RoleCapabilities.has(role, session.content(), RoleCapability.APPLIES_DEVOURED)).possible();
            if (producer) values.add(InformationValue.yesNo(true));
            return List.copyOf(values);
        };
    }

    public static InformationDomain infiltrator(UUID target) {
        return (session, request) -> {
            var values = new LinkedHashSet<InformationValue>();
            values.add(request.mechanicalValue());
            for (String id : session.possibleRoleIds().stream().sorted().toList()) {
                var role = session.content().role(id);
                if (!new PublicWorldQuery(session, request.observer())
                        .roleBeforeNight(target, candidate -> candidate.id().equals(id)).possible()) continue;
                var actions = role.abilityIds().stream().map(session.content()::ability)
                    .filter(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT)
                    .filter(ability -> ability.availabilityRule() != AbilityAvailability.NOT_FIRST_NIGHT || session.round() > 0)
                    .toList();
                if (actions.isEmpty()) values.add(InformationValue.players(List.of()));
                // Conservative alternatives for one standard action. Custom target rules and multiple
                // simultaneous actions require their own joint-world domain, not invented targets.
                if (actions.size() != 1) continue;
                var ability = actions.getFirst();
                if (ability.choiceRequirement() == ChoiceRequirement.OPTIONAL
                        || ability.targetSpec().maximumPlayers() == 0)
                    values.add(InformationValue.players(List.of()));
                if (ability.targetRule() != TargetRules.OTHER_LIVING_PLAYER
                        && ability.targetRule() != TargetRules.LIVING_PLAYER) continue;
                for (var player : session.playersBySeat()) {
                    if (!PublicInformationDomains.aliveBeforeNight(session, player.id())) continue;
                    if (player.id().equals(target) && !ability.targetSpec().allowSelf()) continue;
                    values.add(InformationValue.players(List.of(player.id())));
                }
            }
            return List.copyOf(values);
        };
    }
}
