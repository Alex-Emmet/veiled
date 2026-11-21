package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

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
        return InputInformationDomain.resumable((session, request) -> {
            var votes = new MatchHistoryQueries(session.ledger()).votesBy(round, target);
            if (votes.isEmpty()) return ExactWork.completed(new LiteralInputs(List.of(VoteAuditResult.NO_VOTES.value())));
            boolean shownYes = votes.stream().anyMatch(vote -> vote.lockedIntent() == VoteIntent.YES);
            boolean exhausted = votes.stream().anyMatch(vote -> !vote.aliveAtLock() && !vote.baseYes()
                && vote.lockedIntent() == VoteIntent.YES);
            var recipe = new VoteAudit(target, request.mechanicalValue(), shownYes, exhausted);
            return PublicWorldQuery.beginCapture(session, request.observer(), Set.of())
                .map(world -> new WorldRecipeInputs(world, recipe));
        });
    }

    private record VoteAudit(UUID target, InformationValue truth, boolean shownYes, boolean exhausted)
            implements WorldRecipeInputs.Recipe {
        @Override
        public ExactWork<List<InformationValue>> beginEnumeration(PublicWorldQuery.Inputs world) {
            return new PublicWorldQuery(world).roleBeforeNight(target, role -> !role.voteModifiers().isEmpty()).beginWork()
                .map(roleModifier -> {
                    var values = new LinkedHashSet<InformationValue>();
                    values.add(truth);
                    // No Votes is impossible once a vote fact exists, even when every shown vote is NO.
                    if (roleModifier || exhausted) values.add(VoteAuditResult.DIFFERED.value());
                    if (!exhausted && (shownYes || !roleModifier)) values.add(VoteAuditResult.MATCHED.value());
                    return List.copyOf(values);
                });
        }
    }

    public static InformationDomain apothecary() {
        return InputInformationDomain.resumable((session, request) -> {
            var recipe = new Apothecary(request.mechanicalValue());
            return PublicWorldQuery.beginCapture(session, request.observer(), Set.of())
                .map(world -> new WorldRecipeInputs(world, recipe));
        });
    }

    private record Apothecary(InformationValue truth) implements WorldRecipeInputs.Recipe {
        @Override
        public ExactWork<List<InformationValue>> beginEnumeration(PublicWorldQuery.Inputs world) {
            return new PublicWorldQuery(world).somePlayer(world.seats(),
                    role -> RoleCapabilities.has(role, world.content(), RoleCapability.APPLIES_POISONED)
                        || RoleCapabilities.has(role, world.content(), RoleCapability.APPLIES_DEVOURED)).beginWork()
                .map(producer -> {
                    var values = new LinkedHashSet<InformationValue>();
                    values.add(truth);
                    values.add(InformationValue.yesNo(false));
                    if (producer) values.add(InformationValue.yesNo(true));
                    return List.copyOf(values);
                });
        }
    }

    public static InformationDomain infiltrator(UUID target) {
        return InputInformationDomain.resumable((session, request) -> {
            var truth = request.mechanicalValue();
            var roles = session.possibleRoleIds().stream().sorted().toList();
            var seats = session.playersBySeat().stream().map(player -> player.id()).toList();
            int round = session.round();
            var alive = PublicInformationDomains.beginAliveBeforeNight(session, round);
            return PublicWorldQuery.beginCapture(session, request.observer(), Set.of()).then(world -> alive.map(living ->
                new WorldRecipeInputs(world, new Infiltrator(target, truth, roles,
                    seats.stream().filter(living::contains).toList(), round))));
        });
    }

    private record Infiltrator(UUID target, InformationValue truth, List<String> roles, List<UUID> livingBeforeNight,
            int round) implements WorldRecipeInputs.Recipe {
        private Infiltrator {
            roles = List.copyOf(roles);
            livingBeforeNight = List.copyOf(livingBeforeNight);
        }

        @Override
        public ExactWork<List<InformationValue>> beginEnumeration(PublicWorldQuery.Inputs world) {
            return DomainSearch.filter(roles.iterator(), id -> new PublicWorldQuery(world)
                .roleBeforeNight(target, candidate -> candidate.id().equals(id)).beginWork(), id -> id).map(possible -> {
                    var values = new LinkedHashSet<InformationValue>();
                    values.add(truth);
                    for (String id : possible) addActions(world, world.content().role(id), values);
                    return List.copyOf(values);
                });
        }

        private void addActions(PublicWorldQuery.Inputs world, net.methanium.veiled.game.content.role.definition.RoleDefinition role,
                LinkedHashSet<InformationValue> values) {
            var actions = role.abilityIds().stream().map(world.content()::ability)
                .filter(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT)
                .filter(ability -> ability.availabilityRule() != AbilityAvailability.NOT_FIRST_NIGHT || round > 0)
                .toList();
            if (actions.isEmpty()) values.add(InformationValue.players(List.of()));
            // Conservative alternatives for one standard action. Custom target rules and multiple
            // simultaneous actions require their own joint-world domain, not invented targets.
            if (actions.size() != 1) return;
            var ability = actions.getFirst();
            if (ability.choiceRequirement() == ChoiceRequirement.OPTIONAL
                    || ability.targetSpec().maximumPlayers() == 0)
                values.add(InformationValue.players(List.of()));
            if (ability.targetRule() != TargetRules.OTHER_LIVING_PLAYER
                    && ability.targetRule() != TargetRules.LIVING_PLAYER) return;
            for (UUID player : livingBeforeNight) {
                if (player.equals(target) && !ability.targetSpec().allowSelf()) continue;
                values.add(InformationValue.players(List.of(player)));
            }
        }
    }
}
