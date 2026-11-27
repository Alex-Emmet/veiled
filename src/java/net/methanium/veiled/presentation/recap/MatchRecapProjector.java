package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.PhaseTransitionRecord;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.output.FinalFactIndex;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.action.DeferredChoiceCommitted;
import net.methanium.veiled.game.mechanics.prompt.PromptAnswer;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.AdminDecisionAccepted;
import net.methanium.veiled.game.history.action.TerminalCancellationRecord;
import net.methanium.veiled.game.history.information.KnowledgeGrantRecord;
import net.methanium.veiled.game.history.information.ObservationGeneratedRecord;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.NightProtectionRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.life.RevivalRecord;
import net.methanium.veiled.game.history.meeting.BallotCheckpointRecord;
import net.methanium.veiled.game.history.meeting.BallotCloseRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.query.HistoryTiming;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.history.role.PairedRoleTransitionRecord;
import net.methanium.veiled.game.history.role.PlayerFinalState;
import net.methanium.veiled.game.history.role.PlayerInitialState;
import net.methanium.veiled.game.history.role.RoleChangeRecord;

import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;
import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.mechanics.meeting.*;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.presentation.recap.model.*;

// Projects committed history into recap presentation values.
public final class MatchRecapProjector {
    public MatchRecap project(GameSession session) {
        return project(session.historySnapshot(), session.content());
    }

    public MatchRecap project(net.methanium.veiled.game.history.output.FinalHistorySnapshot snapshot,
            net.methanium.veiled.game.content.ContentCatalog content) {
        return project(snapshot, content, new FinalFactIndex(snapshot.facts()));
    }

    public MatchRecap project(net.methanium.veiled.game.history.output.FinalHistorySnapshot snapshot,
            net.methanium.veiled.game.content.ContentCatalog content, FinalFactIndex index) {
        var facts = new RecapFactIndex(index, content);
        return withTimeline(story(snapshot.result(), facts), facts);
    }

    public MatchRecap story(net.methanium.veiled.game.history.output.FinalResultSnapshot result, RecapFactIndex facts) {
        var summary = summary(result);
        var story = new VictoryStoryProjector().project(result.decision(), facts.outcomeId(), facts,
            summary.bounds().outcomeEvaluatedAfterFactId());
        return new MatchRecap(summary.matchId(), summary.revision(), summary.bounds(), summary.winningTeam(), summary.aborted(),
            summary.players(), story, List.of(), summary.roles(), summary.settings());
    }

    MatchRecap withTimeline(MatchRecap summary, RecapFactIndex facts) {
        return new MatchRecap(summary.matchId(), summary.revision(), summary.bounds(), summary.winningTeam(), summary.aborted(),
            summary.players(), summary.story(), rows(facts), summary.roles(), summary.settings());
    }

    public MatchRecap summary(GameSession session) { return summary(session.historySnapshot().result()); }

    public MatchRecap summary(net.methanium.veiled.game.history.output.FinalResultSnapshot snapshot) {
        var decision = snapshot.decision();
        boolean aborted = decision == null;
        Team winner = aborted ? Team.NEUTRAL : decision.outcome().winningTeam();
        var players = snapshot.players().stream().map(player -> {
            PersonalResult result = PersonalResult.forTeams(player.team(), winner);
            return new RecapPlayer(player.id(), player.name(), player.seat(), player.startingRole(), player.finalRole(),
                player.team(), player.alive(), result);
        }).toList();
        var roles = snapshot.roles().stream().map(role -> new RecapRole(role.id(), role.nameKey(), role.timingKey(),
            role.abilityKey(), role.afterDeathKey(), role.team(), role.archetype(), role.displayedArchetype())).toList();
        return new MatchRecap(snapshot.matchId(), MatchRecap.INITIAL_REVISION, new RecapBounds(snapshot.evaluatedAfterFactId(), snapshot.throughFactId()),
            winner, aborted, players, new VictoryStoryProjector().project(decision, snapshot.outcomeFactId()),
            List.of(), roles, snapshot.settings());
    }

    private List<RecapRow> rows(RecapFactIndex index) {
        List<RecapRow> rows = new ArrayList<>();
        forEachRow(index, rows::add);
        return rows;
    }

    public <E extends Exception> void forEachRow(RecapFactIndex index, RowConsumer<E> rows) throws E {
        RecapSectionKind previous = null;
        int previousRound = -1;
        long occurrence = 0;
        var terminalOutcomeFact = index.fact(index.outcomeId()).orElse(null);
        for (var source : index.facts()) {
            if (source.value() instanceof MatchOutcomeRecord) continue;
            boolean end = source.value() instanceof PhaseTransitionRecord transition && transition.next() == MatchPhase.GAME_END;
            RecordedFact<?> fact = end && terminalOutcomeFact != null
                ? new RecordedFact<>(terminalOutcomeFact.id(), source.context(), terminalOutcomeFact.value()) : source;
            RecapSectionKind kind = section(fact.context().phase());
            if (previous == null || source.value() instanceof PhaseTransitionRecord && (kind != previous || fact.context().round() != previousRound)) {
                occurrence++;
                previous = kind;
                previousRound = fact.context().round();
            }
            RecapMessage message = end && terminalOutcomeFact == null ? RecapMessage.of("result.veiled.history.aborted") : sentence(fact, index);
            if (message == null) continue;
            List<Long> evidence = new ArrayList<>(List.of(fact.id()));
            if (source.id() != fact.id()) evidence.add(source.id());
            List<RecapMessage> details = new ArrayList<>();
            if (fact.value() instanceof ExecutionRecord execution)
                index.executionBallotFactId(execution).ifPresent(evidence::add);
            ActionExecutionId grouped = null;
            ActionExecutionId selected = switch (fact.value()) {
                case AbilityDecisionRecord decision -> decision.executionId();
                case DeferredChoiceCommitted commitment -> commitment.executionId();
                default -> null;
            };
            if (selected != null) {
                var resolution = index.resolution(selected).orElse(null);
                if (resolution != null && sameSection(fact, resolution)) grouped = selected;
                else if (resolution != null && fact.value() instanceof DeferredChoiceCommitted) evidence.add(resolution.id());
            }
            if (fact.value() instanceof ActionResolutionRecord resolution && resolution.executionId() != null) {
                var decision = index.decision(resolution.executionId()).orElse(null);
                if (decision != null && sameSection(fact, decision)) continue;
                if (decision != null && decision.value() instanceof DeferredChoiceCommitted) evidence.add(decision.id());
                grouped = resolution.executionId();
            }
            ActionExecutionId effect = index.effectExecution(fact.id());
            if (effect != null && !(fact.value() instanceof Observation)) {
                var resolution = index.resolution(effect).orElse(null);
                var decision = index.decision(effect).orElse(null);
                var anchor = decision != null && resolution != null && sameSection(decision, resolution) ? decision : resolution;
                if (anchor != null && sameSection(fact, anchor)) continue;
            }
            if (grouped != null) {
                index.resolution(grouped).ifPresent(resolution -> {
                    RecapMessage result = sentence(resolution, index);
                    if (result != null && resolution.id() != fact.id()) details.add(result);
                    evidence.add(resolution.id());
                    var record = (ActionResolutionRecord) resolution.value();
                    for (long id : record.committedEffectFactIds()) index.fact(id).ifPresent(child -> {
                        if (child.value() instanceof Observation || index.effectExecution(child.id()) == null
                                || !sameSection(fact, child)) return;
                        RecapMessage detail = sentence(child, index);
                        if (detail != null) { details.add(detail); evidence.add(child.id()); }
                    });
                });
            }
            if (fact.value() instanceof Observation observation && observation.unreliable()) {
                details.add(RecapMessage.of("result.veiled.history.information.unreliable"));
                observation.provenance().unreliabilityCauses().stream().sorted().forEach(cause ->
                    details.add(RecapMessage.of("result.veiled.history.information.unreliable." + cause.name().toLowerCase(java.util.Locale.ROOT))));
                RecapMessage mechanical = reading(observation.mechanicalValue(), observation.sourceAbilityId(), observation.subject(), observation.sourceRound());
                if (mechanical != null) details.add(RecapMessage.of("result.veiled.history.information.mechanical", new RecapMessage.Nested(mechanical)));
            }
            if (fact.value() instanceof Observation observation) {
                RecapSectionKind sourceKind = section(observation.sourcePhase());
                if (sourceKind != kind || observation.sourceRound() != fact.context().round())
                    details.add(RecapMessage.of("result.veiled.history.information.source_" + sourceKind.name().toLowerCase(java.util.Locale.ROOT),
                        new RecapMessage.Number(displayRound(observation.sourceRound(), sourceKind))));
                for (var registration : observation.provenance().registrations()) {
                    var actual = registration.actualIdentity(); var registered = registration.registeredIdentity();
                    if (!actual.roleId().equals(registered.roleId())) details.add(RecapMessage.of("result.veiled.history.information.registration",
                        new RecapMessage.Player(registration.subject()), new RecapMessage.Role(actual.roleId()), new RecapMessage.Role(registered.roleId())));
                    if (actual.team() != registered.team()) details.add(RecapMessage.of("result.veiled.history.information.registration_team",
                        new RecapMessage.Player(registration.subject()), new RecapMessage.TeamRef(actual.team()), new RecapMessage.TeamRef(registered.team())));
                    if (actual.archetype() != registered.archetype()) details.add(RecapMessage.of("result.veiled.history.information.registration_archetype",
                        new RecapMessage.Player(registration.subject()), new RecapMessage.ArchetypeRef(actual.archetype()), new RecapMessage.ArchetypeRef(registered.archetype())));
                }
                if (index.outcomeId() != 0 && index.outcomeId() < fact.id())
                    details.add(RecapMessage.of("result.veiled.history.information.after_outcome"));
            }
            Optional<BallotTooltipView> ballot = Optional.empty();
            if (fact.value() instanceof NominationRecord nomination) {
                var checkpoint = index.checkpoint(nomination.nominationId());
                var close = index.close(nomination.nominationId());
                checkpoint.ifPresent(value -> evidence.add(value.id()));
                close.ifPresent(value -> evidence.add(value.id()));
                ballot = checkpoint.map(value -> ballot(value.value(), index));
                index.voteOutcome(nomination.nominationId()).ifPresent(value -> {
                    evidence.add(value.id());
                    var outcome = value.value();
                    if (outcome.scoreRequiredForBoard() != null) details.add(RecapMessage.of("result.veiled.history.board.score_required",
                        new RecapMessage.Number(outcome.placementScore()), new RecapMessage.Number(outcome.scoreRequiredForBoard())));
                    if (outcome.thresholdBypassed()) details.add(RecapMessage.of("result.veiled.history.board.threshold_bypassed"));
                    for (var block : outcome.qualificationBlocks()) {
                        if (block.sourceActor() != null && block.sourceRoleId() != null)
                            details.add(RecapMessage.of("result.veiled.history.board.qualification_block",
                                new RecapMessage.Player(block.sourceActor()), new RecapMessage.Role(block.sourceRoleId())));
                    }
                });
            }
            rows.accept(new RecapRow(fact.id(), new RecapSectionId(displayRound(fact.context().round(), kind), kind, occurrence),
                message, details, ballot, evidence));
        }
    }

    @FunctionalInterface
    public interface Timeline {
        void write(RowConsumer<java.io.IOException> rows) throws java.io.IOException;
    }

    @FunctionalInterface
    public interface RowConsumer<E extends Exception> {
        void accept(RecapRow row) throws E;
    }

    private int displayRound(int round, RecapSectionKind kind) {
        return HistoryTiming.displayRound(round, switch (kind) {
            case STARTING -> MatchPhase.STARTING;
            case NIGHT -> MatchPhase.NIGHT_SELECTION;
            case MORNING -> MatchPhase.MORNING;
            case FREE_DAY -> MatchPhase.FREE_DAY;
            case MEETING -> MatchPhase.MEETING;
            case RETURN_HOME -> MatchPhase.RETURN_HOME;
            case MATCH_END -> MatchPhase.GAME_END;
        });
    }
    private boolean sameSection(RecordedFact<?> first, RecordedFact<?> second) {
        return first.context().round() == second.context().round() && section(first.context().phase()) == section(second.context().phase());
    }

    private RecapMessage sentence(RecordedFact<?> fact, RecapFactIndex index) {
        if (fact.value() instanceof net.methanium.veiled.game.history.action.AdminDecisionAccepted accepted)
            return RecapMessage.of("result.veiled.history.admin_input", new RecapMessage.Text(accepted.administrator().name()),
                new RecapMessage.Player(accepted.decision().owner()));
        Object value = fact.value();
        if (value instanceof PlayerInitialState player) {
            if (player.apparentRole() != null && !player.apparentRole().roleId().equals(player.actualRole().roleId()))
                return RecapMessage.of("result.veiled.history.start.apparent", new RecapMessage.Player(player.player()),
                    new RecapMessage.Role(player.actualRole().roleId()), new RecapMessage.Role(player.apparentRole().roleId()));
            return RecapMessage.of("result.veiled.history.start.actual", new RecapMessage.Player(player.player()),
                new RecapMessage.Role(player.actualRole().roleId()));
        }
        if (value instanceof ExecutionRecord execution)
            return RecapMessage.of(execution.died() ? "result.veiled.history.execution.died" : "result.veiled.history.execution.survived",
                new RecapMessage.Player(execution.player()));
        if (value instanceof DeathRecord death) {
            boolean execution = index.isExecutionDeath(death.victim(), death.batchId());
            return execution ? null : RecapMessage.of("result.veiled.history.death", new RecapMessage.Player(death.victim()));
        }
        if (value instanceof RevivalRecord revival)
            return RecapMessage.of("result.veiled.history.revival", new RecapMessage.Player(revival.target()));
        if (value instanceof MatchOutcomeRecord outcome)
            return RecapMessage.of("result.veiled.history.outcome", new RecapMessage.Nested(
                RecapMessage.of("result.veiled.winning." + (outcome.outcome().winningTeam() == Team.NEUTRAL ? "aborted"
                    : outcome.outcome().winningTeam().name().toLowerCase(java.util.Locale.ROOT)))));
        if (value instanceof net.methanium.veiled.game.mechanics.win.model.WinTraceFact trace && trace.claim() != null && trace.blocker().owner() != null) {
            String state = switch (trace.kind()) {
                case CLAIM_BLOCKED -> "blocked";
                case RELEASED -> "released";
                case CLAIM_WITHDRAWN -> "withdrawn";
                case ACTIVATED -> null;
            };
            if (state != null) return RecapMessage.of("result.veiled.history.win_" + state,
                new RecapMessage.Player(trace.blocker().owner()), new RecapMessage.Nested(
                    RecapPresentationRegistry.endingTitle(trace.claim().ruleId())));
        }
        if (value instanceof NightStatusApplicationRecord status)
            return RecapMessage.of("result.veiled.history.status", new RecapMessage.Player(status.target()),
                new RecapMessage.Nested(RecapPresentationRegistry.statusName(status.statusId())));
        if (value instanceof NightProtectionRecord protection)
            return RecapMessage.of("result.veiled.history.protected", new RecapMessage.Player(protection.target()));
        if (value instanceof NightLethalAttemptRecord attempt)
            return RecapMessage.of("result.veiled.history.attacked", new RecapMessage.Player(attempt.target()));
        if (value instanceof PairedRoleTransitionRecord transition) {
            List<RecapMessage> changes = new ArrayList<>();
            addTeamChange(changes, transition.firstBefore(), transition.firstAfter());
            addTeamChange(changes, transition.secondBefore(), transition.secondAfter());
            if (!changes.isEmpty()) return RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(changes));
        }
        if (value instanceof ObservationGeneratedRecord generated) {
            var observation = generated.observation();
            RecapMessage reading = reading(observation.deliveredValue(), observation.sourceAbilityId(), observation.subject(), observation.sourceRound());
            if (reading != null) return RecapMessage.of(index.wasDelivered(fact.id())
                    ? "result.veiled.history.information.generated" : "result.veiled.history.information.generated_undelivered",
                new RecapMessage.Player(generated.observation().observer()), new RecapMessage.Nested(reading));
        }
        if (value instanceof RoleChangeRecord change) {
            var cause = index.adminRoleChange(fact.id());
            if (cause.isPresent()) return RecapMessage.of("result.veiled.history.role_change.admin",
                new RecapMessage.Player(change.player()), new RecapMessage.Role(change.previousRole()),
                new RecapMessage.Role(change.newRole()), new RecapMessage.Text(cause.get().actor().name()));
            return RecapMessage.of("result.veiled.history.role_change", new RecapMessage.Player(change.player()),
                new RecapMessage.Role(change.previousRole()), new RecapMessage.Role(change.newRole()));
        }
        if (value instanceof net.methanium.veiled.game.participant.admin.AdminRoleChangeRecord) return null;
        if (value instanceof AbilityDecisionRecord decision) {
            var actor = new RecapMessage.Player(decision.actor());
            var ability = ability(index, decision.abilityId());
            if (decision.kind() == AbilityDecisionRecord.DecisionKind.PASSED)
                return RecapMessage.of("result.veiled.history.pass", actor, ability);
            if (decision.target() != null && !(decision.target() instanceof net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget)) {
                var targets = targets(decision.target());
                return RecapMessage.of("result.veiled.history.choice", actor, new RecapMessage.Sequence(targets), ability);
            }
            return RecapMessage.of("result.veiled.history.choice_without_target", actor, ability);
        }
        if (value instanceof DeferredChoiceCommitted commitment) {
            var actor = new RecapMessage.Player(commitment.owner());
            var ability = ability(index, commitment.abilityId());
            if (!(commitment.answer() instanceof PromptAnswer.Target target))
                return RecapMessage.of("result.veiled.history.pass", actor, ability);
            var message = RecapMessage.of("result.veiled.history.choice", actor,
                new RecapMessage.Sequence(targets(target.value())), ability);
            return commitment.recoveryReason() == null ? message
                : RecapMessage.of("result.veiled.history.deferred_recovery", new RecapMessage.Nested(message));
        }
        if (value instanceof ActionResolutionRecord resolution && resolution.actor() != null && resolution.abilityId() != null) {
            var suffix = resolution.interruption() != null && resolution.interruption().effectsApplied()
                ? "interrupted_after_effects" : resolution.status().name().toLowerCase(java.util.Locale.ROOT);
            var message = RecapMessage.of("result.veiled.history.resolution." + suffix,
                new RecapMessage.Player(resolution.actor()),
                ability(index, resolution.abilityId()));
            var administrative = index.adminExecution(resolution.executionId());
            return administrative.isEmpty() ? message : RecapMessage.of("result.veiled.history.admin_execution",
                new RecapMessage.Nested(message), new RecapMessage.Text(administrative.get().administrator().name()));
        }
        if (value instanceof Observation observation) {
            RecapMessage reading = reading(observation.deliveredValue(), observation.sourceAbilityId(), observation.subject(), observation.sourceRound());
            if (reading == null) return null;
            boolean terminal = index.outcomeId() != 0 && index.outcomeId() < fact.id();
            var subjects = observation.subject().players().stream().map(id ->
                RecapMessage.of("result.veiled.value.player", new RecapMessage.Player(id))).toList();
            String abilityId = observation.sourceAbilityId();
            if (abilityId != null && abilityId.startsWith("collector_copy/")) abilityId = "collector_copy";
            if (abilityId != null && index.abilityName(abilityId) != null && !subjects.isEmpty())
                return RecapMessage.of("result.veiled.history.information.subject", new RecapMessage.Player(observation.observer()),
                    new RecapMessage.Sequence(subjects), ability(index, abilityId),
                    new RecapMessage.Nested(reading));
            if (abilityId != null && index.abilityName(abilityId) != null)
                return RecapMessage.of("result.veiled.history.information.source", new RecapMessage.Player(observation.observer()),
                    ability(index, abilityId), new RecapMessage.Nested(reading));
            if (!subjects.isEmpty())
                return RecapMessage.of("result.veiled.history.information.subject_unknown_source", new RecapMessage.Player(observation.observer()),
                    new RecapMessage.Sequence(subjects), new RecapMessage.Nested(reading));
            return RecapMessage.of(terminal ? "result.veiled.history.information.terminal" : "result.veiled.history.information.delivered",
                new RecapMessage.Player(observation.observer()), new RecapMessage.Nested(reading));
        }
        if (value instanceof KnowledgeGrantRecord grant) {
            RecapMessage reading = reading(grant.entry().value(), grant.sourceAbilityId(), grant.entry().subject(), grant.entry().round());
            if (reading != null) return RecapMessage.of("result.veiled.history.information.delivered",
                new RecapMessage.Player(grant.recipient()), new RecapMessage.Nested(reading));
        }
        if (value instanceof TerminalCancellationRecord cancellation && cancellation.actor() != null && cancellation.abilityId() != null)
            return RecapMessage.of("result.veiled.history.action.cancelled", new RecapMessage.Player(cancellation.actor()),
                ability(index, cancellation.abilityId()));
        if (value instanceof NominationRecord nomination) {
            var checkpoint = index.checkpoint(nomination.nominationId());
            var close = index.close(nomination.nominationId());
            if (checkpoint.isEmpty() || close.isEmpty() || close.get().value().status() != BallotCloseRecord.Status.COMPLETED)
                return RecapMessage.of(close.isPresent() && close.get().value().status() == BallotCloseRecord.Status.INTERRUPTED_BY_MATCH_END
                        ? "result.veiled.history.nomination_interrupted" : "result.veiled.history.nomination_unavailable", new RecapMessage.Player(nomination.nominator()),
                    new RecapMessage.Player(nomination.nominee()));
            var count = checkpoint.get().value();
            var outcome = index.voteOutcome(nomination.nominationId()).map(RecordedFact::value).orElse(null);
            return RecapMessage.of("result.veiled.history.nomination", new RecapMessage.Player(nomination.nominator()),
                new RecapMessage.Player(nomination.nominee()), new RecapMessage.Number(outcome == null ? count.yesCount() : outcome.yesVotes()),
                new RecapMessage.Number(outcome == null ? count.requiredCount() : outcome.requiredVotes()), new RecapMessage.Nested(board(close.get().value().boardUpdate())));
        }
        return null;
    }

    private void addTeamChange(List<RecapMessage> changes, HistoricalIdentity before, HistoricalIdentity after) {
        if (before.effectiveTeam() != after.effectiveTeam())
            changes.add(RecapMessage.of("result.veiled.history.team_change", new RecapMessage.Player(after.player()),
                new RecapMessage.TeamRef(before.effectiveTeam()), new RecapMessage.TeamRef(after.effectiveTeam())));
    }

    private RecapMessage information(InformationValue value) {
        if (value == null) return null;
        return switch (value.type()) {
            case BOOLEAN -> RecapMessage.of(Boolean.TRUE.equals(value.booleanValue()) ? "result.veiled.vote.yes" : "result.veiled.vote.no");
            case INTEGER -> RecapMessage.of("result.veiled.value.number", new RecapMessage.Number(value.integerValue()));
            case TEXT -> RecapMessage.of("result.veiled.value.text", new RecapMessage.Text(value.textValue()));
            case ROLE -> RecapMessage.of("result.veiled.value.role", new RecapMessage.Role(value.roleId()));
            case PLAYER -> RecapMessage.of("result.veiled.value.player", new RecapMessage.Player(value.player()));
            case PLAYERS -> RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(value.players().stream()
                .map(id -> RecapMessage.of("result.veiled.value.player", new RecapMessage.Player(id))).toList()));
            case ROLES -> RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(value.roleIds().stream()
                .map(id -> RecapMessage.of("result.veiled.value.role", new RecapMessage.Role(id))).toList()));
            case PLAYER_ROLE_PAIRS -> RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(value.playerRoles().stream()
                .map(pair -> RecapMessage.of("result.veiled.value.player_role", new RecapMessage.Player(pair.player()), new RecapMessage.Role(pair.roleId()))).toList()));
            case CANDIDATE_ROLE -> value.candidateRole().noMatchingRegistration()
                ? RecapMessage.of("result.veiled.value.no_match")
                : RecapMessage.of("result.veiled.value.candidates", new RecapMessage.Sequence(value.candidateRole().players().stream()
                    .map(id -> RecapMessage.of("result.veiled.value.player", new RecapMessage.Player(id))).toList()),
                    new RecapMessage.Role(value.candidateRole().roleId()));
            case RECEIVED_INFORMATION -> RecapMessage.of("result.veiled.value.received", new RecapMessage.Player(value.receivedInformation().recipient()),
                new RecapMessage.Nested(reading(value.receivedInformation().deliveredValue(), value.receivedInformation().sourceId(),
                    value.receivedInformation().originalSubject(), -1)));
            case TEAM -> RecapMessage.of("result.veiled.value.team", new RecapMessage.TeamRef(Team.valueOf(value.roleId().toUpperCase(java.util.Locale.ROOT))));
            case ARCHETYPE -> RecapMessage.of("result.veiled.value.archetype", new RecapMessage.ArchetypeRef(net.methanium.veiled.game.content.role.definition.RoleArchetype.valueOf(value.roleId().toUpperCase(java.util.Locale.ROOT))));
            case GRIMOIRE -> RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(value.grimoire().stream()
                .map(entry -> RecapMessage.of("result.veiled.value.player_role", new RecapMessage.Player(entry.player()), new RecapMessage.Role(entry.roleId()))).toList()));
        };
    }

    private RecapMessage reading(InformationValue value, String source, net.methanium.veiled.game.knowledge.information.value.InformationSubject subject, int round) {
        var specialized = new RecapInformationProjector().project(value, source, subject, round);
        return specialized == null ? information(value) : specialized;
    }

    private RecapMessage board(BoardUpdate update) {
        if (update instanceof BoardUpdate.Added added)
            return RecapMessage.of("result.veiled.history.board.added", new RecapMessage.Player(added.entry().nominee()));
        if (update instanceof BoardUpdate.Replaced replaced)
            return RecapMessage.of("result.veiled.history.board.replaced", new RecapMessage.Player(replaced.added().nominee()),
                new RecapMessage.Player(replaced.removed().nominee()));
        if (update instanceof BoardUpdate.Rejected rejected) return RecapMessage.of(switch (rejected.reason()) {
            case PASSING_THRESHOLD_NOT_MET -> "result.veiled.history.board.threshold_failed";
            case QUALIFICATION_BLOCKED -> "result.veiled.history.board.qualification_blocked";
            case NOMINEE_NOT_LIVING -> "result.veiled.history.board.nominee_dead";
            case ALREADY_ON_BOARD -> "result.veiled.history.board.already_on_board";
            case PLACEMENT_SCORE_TOO_LOW -> "result.veiled.history.board.score_too_low";
        });
        return RecapMessage.of("result.veiled.history.board.not_placed");
    }

    private BallotTooltipView ballot(BallotCheckpointRecord checkpoint, RecapFactIndex index) {
        Map<UUID, BallotCheckpointRecord.Row> votes = new HashMap<>();
        checkpoint.votes().forEach(row -> votes.put(row.voter(), row));
        List<BallotVoterView> voters = checkpoint.order().stream().map(id -> {
            var vote = votes.get(id);
            if (vote == null) return new BallotVoterView(id, BallotEntryStatus.NOT_REACHED, null, null, List.of());
            BallotEntryStatus status = vote.counted() == EffectiveVoteState.PENDING ? BallotEntryStatus.PENDING_AT_CLOSE : BallotEntryStatus.LOCKED;
            List<RecapMessage> reasons = new ArrayList<>();
            if (!vote.counted().name().equals(vote.shown().name())) {
                if (!vote.changes().isEmpty()) {
                    var cause = vote.changes().getLast().cause();
                    if (cause.sourcePlayer() != null && (cause.reasonId().equals("master_unlocked")
                            || cause.reasonId().equals("master_without_base_yes")))
                        reasons.add(RecapMessage.of("result.veiled.ballot.reason." + cause.reasonId(),
                            new RecapMessage.Player(cause.sourcePlayer())));
                    else if (cause.reasonId().equals("devoured") && cause.sourcePlayer() != null)
                        reasons.add(RecapMessage.of("result.veiled.ballot.reason.devoured", new RecapMessage.Player(cause.sourcePlayer())));
                    else if (cause.reasonId().equals("forced_yes") && cause.sourcePlayer() != null && cause.sourceRoleId() != null)
                        reasons.add(RecapMessage.of("result.veiled.ballot.reason.forced_yes_rule",
                            new RecapMessage.Player(cause.sourcePlayer()), new RecapMessage.Role(cause.sourceRoleId())));
                    else if ((cause.reasonId().equals("first_yes_cancelled") || cause.reasonId().equals("forced_yes"))
                            && cause.sourcePlayer() != null && cause.sourceAbilityId() != null)
                        reasons.add(RecapMessage.of("result.veiled.ballot.reason." + cause.reasonId(),
                            new RecapMessage.Player(cause.sourcePlayer()), ability(index, cause.sourceAbilityId())));
                    else if (cause.reasonId().equals("devoured") || cause.reasonId().equals("first_yes_cancelled"))
                        reasons.add(RecapMessage.of("result.veiled.ballot.reason." + cause.reasonId() + "_unattributed"));
                } else if (vote.baseCause() == BaseVoteCause.NO_GHOST_VOTES)
                    reasons.add(RecapMessage.of("result.veiled.ballot.reason.no_ghost_vote"));
                else if (vote.baseCause() == BaseVoteCause.DEVOURED) {
                    var locked = index.lockedVote(checkpoint.nominationId(), id);
                    var source = locked == null ? null : locked.baseCauseSource();
                    reasons.add(source != null && source.sourcePlayer() != null
                        ? RecapMessage.of("result.veiled.ballot.reason.devoured", new RecapMessage.Player(source.sourcePlayer()))
                        : RecapMessage.of("result.veiled.ballot.reason.devoured_unattributed"));
                }
            }
            return new BallotVoterView(id, status, vote.shown(), vote.counted(), reasons);
        }).toList();
        return new BallotTooltipView(checkpoint.nominationId(), voters);
    }

    private RecapSectionKind section(MatchPhase phase) {
        return switch (phase) {
            case STARTING -> RecapSectionKind.STARTING;
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> RecapSectionKind.NIGHT;
            case MORNING -> RecapSectionKind.MORNING;
            case FREE_DAY -> RecapSectionKind.FREE_DAY;
            case MEETING -> RecapSectionKind.MEETING;
            case RETURN_HOME -> RecapSectionKind.RETURN_HOME;
            case GAME_END -> RecapSectionKind.MATCH_END;
        };
    }

    private RecapMessage.Nested ability(RecapFactIndex index, String id) {
        String key = index.abilityName(id);
        return new RecapMessage.Nested(RecapPresentationRegistry.abilityName(key));
    }

    private List<RecapMessage> targets(net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target) {
        return switch (target) {
            case net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerRoleGuessTarget guess -> List.of(RecapMessage.of(
                "result.veiled.value.player_role", new RecapMessage.Player(guess.player()), new RecapMessage.Role(guess.roleId())));
            case net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.GuessListTarget guesses -> guesses.guesses().stream().map(guess -> RecapMessage.of(
                "result.veiled.value.player_role", new RecapMessage.Player(guess.player()), new RecapMessage.Role(guess.roleId()))).toList();
            case net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.RoleTarget role -> List.of(RecapMessage.of("result.veiled.value.role", new RecapMessage.Role(role.roleId())));
            case net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.TextTarget text -> List.of(RecapMessage.of("result.veiled.value.text", new RecapMessage.Text(text.text())));
            case net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerDirectionTarget direction -> List.of(RecapMessage.of("result.veiled.value.player", new RecapMessage.Player(direction.playerId())),
                RecapMessage.of("result.veiled.value.direction." + direction.direction().name().toLowerCase(java.util.Locale.ROOT)));
            default -> target.explicitPlayers().stream().map(id -> RecapMessage.of("result.veiled.value.player", new RecapMessage.Player(id))).toList();
        };
    }
}
