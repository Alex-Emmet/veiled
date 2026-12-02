package net.methanium.veiled.game.content.core;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.content.core.roles.state.SelectedRoleState;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.history.life.RevivalRecord;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.night.NightDeferralService.NightDeferred;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.knowledge.information.domain.DomainInputs;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.InputInformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.PublicNightDomainInputs;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.knowledge.information.publicmodel.HistoryPrefix;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicNightInputs;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

final class CorePublicNightHistory {
    private CorePublicNightHistory() {}

    // The cutoff and participant fields freeze when the ability creates the domain; later slices read only that prefix.
    static InformationDomain coroner(GameSession session, UUID observer) {
        var grants = CorePublicLethalPolicies.grants(session.content(), session.possibleRoleIds());
        var night = beginInputs(session);
        // Public lethal policies query roles before the current or an earlier resolved night.
        var rounds = java.util.stream.IntStream.rangeClosed(0, session.round()).boxed().collect(java.util.stream.Collectors.toSet());
        ExactWork<DomainInputs> frozen = PublicWorldQuery.beginCapture(session, observer, java.util.Set.of(), rounds)
            .then(world -> night.map(captured -> new PublicNightDomainInputs(captured, world, grants)));
        return InputInformationDomain.resumable((current, request) -> frozen);
    }

    private static ExactWork<PublicNightInputs> beginInputs(GameSession session) {
        int round = session.round();
        var deferrals = new HistoryPrefix(session.ledger());
        var history = new HistoryPrefix(session.ledger());
        var seats = session.playersBySeat().stream().map(GamePlayer::id).toList();
        int plagueInterval = session.matchParameters().roleRules().get(CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL);
        var content = session.content();
        var targetingRoles = content.roles().values().stream().filter(role ->
            role.abilityIds().stream().map(content::ability).anyMatch(ability ->
                ability.id().equals("hydra_resolve") || ability.trigger() == AbilityTrigger.ACTIVE_NIGHT
                    && ability.targetSpec().maximumPlayers() > 0)).map(role -> role.id()).collect(Collectors.toUnmodifiableSet());
        var executions = session.ledger().successfulExecutionsInRound(round).stream()
            .map(execution -> new PublicNightInputs.Execution(execution.player(), SelectedRoleState.yesVoters(session, execution))).toList();
        var flohCompliant = new LinkedHashSet<UUID>();
        if (!executions.isEmpty()) {
            var nominators = session.ledger().nominationsInRound(round).stream().map(record -> record.nominator())
                .collect(java.util.stream.Collectors.toSet());
            session.ledger().votesInRound(round).stream().filter(vote -> vote.baseYes() && nominators.contains(vote.voter()))
                .map(vote -> vote.voter()).forEach(flohCompliant::add);
        }

        return new ExactWork<>() {
            private final LinkedHashSet<Integer> deferredRounds = new LinkedHashSet<>();
            private final LinkedHashSet<UUID> aliveBefore = new LinkedHashSet<>(seats);
            private final LinkedHashSet<UUID> aliveBeforePrevious = new LinkedHashSet<>(seats);
            private final LinkedHashSet<UUID> victims = new LinkedHashSet<>();
            private final LinkedHashSet<UUID> daytimeVictims = new LinkedHashSet<>();
            private final LinkedHashMap<UUID, UUID> choices = new LinkedHashMap<>();
            private int previousResolvedRound = Integer.MIN_VALUE;
            private PublicNightInputs result;

            @Override
            public boolean advance(ResolutionWorkBudget budget) {
                if (result != null) return true;
                if (!deferrals.visit(budget, fact -> {
                    if (fact.value() instanceof NightDeferred deferred) deferredRounds.add(deferred.round());
                })) return false;
                if (previousResolvedRound == Integer.MIN_VALUE) {
                    previousResolvedRound = round - 1;
                    while (deferredRounds.contains(previousResolvedRound)) previousResolvedRound--;
                }
                if (!history.visit(budget, this::visit)) return false;
                result = new PublicNightInputs(round, previousResolvedRound, seats, victims, aliveBefore, aliveBeforePrevious,
                    List.copyOf(daytimeVictims), executions, choices, flohCompliant, plagueInterval, targetingRoles);
                return true;
            }

            private void visit(net.methanium.veiled.game.history.RecordedFact<?> fact) {
                int factRound = fact.context().round();
                boolean night = fact.context().phase() == MatchPhase.NIGHT_RESOLUTION;
                switch (fact.value()) {
                    case DeathRecord death -> {
                        if (factRound == round && night) victims.add(death.victim());
                        if (factRound == round && !night) daytimeVictims.add(death.victim());
                        if (factRound < round || factRound == round && !night) aliveBefore.remove(death.victim());
                        if (factRound < previousResolvedRound || factRound == previousResolvedRound && !night) aliveBeforePrevious.remove(death.victim());
                    }
                    case RevivalRecord revival -> {
                        if (factRound < round || factRound == round && !night) aliveBefore.add(revival.target());
                        if (factRound < previousResolvedRound || factRound == previousResolvedRound && !night) aliveBeforePrevious.add(revival.target());
                    }
                    case PublicActionRecord action when factRound == round && action.round() == round && !night && action.abilityId().equals("moonchild_choice")
                            && action.target() instanceof AbilityTarget.PlayerTarget target -> choices.put(action.actor(), target.playerId());
                    default -> {}
                }
            }

            @Override
            public PublicNightInputs completedValue() {
                if (result == null) throw new IllegalStateException("Night capture is incomplete");
                return result;
            }
        };
    }
}
