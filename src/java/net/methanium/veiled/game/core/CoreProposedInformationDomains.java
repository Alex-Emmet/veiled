package net.methanium.veiled.game.core;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.history.MatchHistoryQueries;
import net.methanium.veiled.game.history.VoteAuditResult;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.PublicInformationDomains;
import net.methanium.veiled.game.information.PublicWorldQuery;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.role.synergy.RoleCapabilities;
import net.methanium.veiled.game.role.synergy.RoleCapability;

public final class CoreProposedInformationDomains {
    private CoreProposedInformationDomains() {}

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
