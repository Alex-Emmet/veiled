package net.methanium.veiled.journal;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.text.GameTerm;

import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.VoteOutcomeRecord;
import net.methanium.veiled.game.history.VoteRecord;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.history.RoleChangeRecord;
import net.methanium.veiled.game.history.NightProtectionRecord;
import net.methanium.veiled.game.history.MatchOutcomeRecord;

public final class PostGameNarrativeAnalyzer {
    private final JournalFormatter format;
    private final NarrativeSourceLabeler labels;

    public PostGameNarrativeAnalyzer(JournalFormatter format) { this(format, null); }

    PostGameNarrativeAnalyzer(JournalFormatter format, NarrativeSourceLabeler labels) {
        this.format = format;
        this.labels = labels;
    }

    public List<StoryThread> analyze(MatchLedger ledger) {
        List<StoryThread> threads = new ArrayList<>();
        var index = new NarrativeFactIndex(ledger);
        var deaths = new NarrativeDeathAnalyzer(format, labels);
        var information = new JournalInformationRenderer(format);
        for (RecordedFact<?> fact : ledger.timeline()) {
            var causal = CausalFactDescriptions.describe(fact.value(), format);
            if (causal != null) {
                threads.add(new StoryThread(causal.kind(), StoryThread.Relationship.CAUSAL,
                    StoryThread.Importance.NOTABLE, List.of(fact.id()), causal.text(), causal.terms()));
                continue;
            }
            if (fact.value() instanceof Observation observation) {
                var changed = observation.provenance().registrations().stream()
                    .filter(net.methanium.veiled.game.information.registration.RegistrationResolution::changed).toList();
                boolean distorted = !observation.mechanicalValue().equals(observation.deliveredValue());
                if (changed.isEmpty() && !observation.unreliable()) continue;
                StringBuilder hint = new StringBuilder(format.player(observation.observer()))
                    .append(" received ").append(information.render(observation, observation.deliveredValue())).append('.');
                for (var registration : changed) {
                    hint.append(' ').append(format.player(registration.subject())).append(" was actually ")
                        .append(format.role(registration.actualIdentity().roleId())).append(" and registered as ")
                        .append(format.role(registration.registeredIdentity().roleId())).append(" for this query.");
                }
                if (distorted) hint.append(" The undistorted mechanical result was ")
                    .append(information.render(observation, observation.mechanicalValue())).append('.');
                var unreliability = new NarrativeUnreliabilityRenderer();
                String reliability = unreliability.describe(observation);
                if (observation.unreliable()) hint.append(" Reliability context: ")
                    .append(reliability == null ? "the recorded information was unreliable; no cause was recorded" : reliability).append('.');
                var terms = new java.util.LinkedHashSet<>(unreliability.terminology(observation.provenance().unreliabilityCauses()));
                if (observation.unreliable()) terms.add(GameTerm.UNRELIABLE_INFORMATION);
                if (!changed.isEmpty()) terms.addAll(Set.of(GameTerm.REGISTRATION, GameTerm.TRUE_IDENTITY));
                threads.add(new StoryThread(StoryThread.Kind.INFORMATION_INTERACTION,
                    StoryThread.Relationship.EXPLANATORY, StoryThread.Importance.NOTABLE, List.of(fact.id()), hint.toString(), terms));
            } else if (fact.value() instanceof VoteOutcomeRecord vote) {
                analyzeVote(ledger, index, fact, vote, threads);
            } else if (fact.value() instanceof DeathRecord death) {
                threads.add(deaths.analyze(ledger, index, fact, death));
            } else if (fact.value() instanceof RoleChangeRecord change) {
                threads.add(new StoryThread(StoryThread.Kind.ROLE_CHANGE, StoryThread.Relationship.CAUSAL,
                    StoryThread.Importance.NOTABLE, List.of(fact.id()), format.player(change.player()) + " changed from "
                        + format.role(change.previousRole()) + " to " + format.role(change.newRole()) + "."));
            } else if (fact.value() instanceof NightProtectionRecord protection) {
                threads.add(new StoryThread(StoryThread.Kind.PROTECTION, StoryThread.Relationship.EXPLANATORY,
                    StoryThread.Importance.NOTABLE, List.of(fact.id()), format.player(protection.target())
                        + " received protection from " + format.player(protection.actor()) + ".", Set.of(GameTerm.SAFE)));
            } else if (fact.value() instanceof MatchOutcomeRecord outcome) {
                threads.add(new StoryThread(StoryThread.Kind.OUTCOME, StoryThread.Relationship.OUTCOME_BOUNDARY,
                    StoryThread.Importance.TURNING_POINT, List.of(fact.id()), "Victory was evaluated after fact #"
                        + outcome.evaluatedAfterFactId() + " and awarded "
                        + (outcome.outcome().winningTeam() == net.methanium.veiled.game.role.Team.BAD ? "Evil"
                            : format.team(outcome.outcome().winningTeam())) + " the win."
                        + (outcome.outcome().reasonTranslationKey() == null ? "" : " "
                            + EnglishCatalog.plainText(outcome.outcome().reasonTranslationKey()))));
            }
        }
        return List.copyOf(threads);
    }

    private void analyzeVote(MatchLedger ledger, NarrativeFactIndex index, RecordedFact<?> fact, VoteOutcomeRecord outcome,
            List<StoryThread> threads) {
        List<VoteRecord> votes = ledger.votes().stream()
            .filter(vote -> vote.nominationId() == outcome.nominationId()).toList();
        List<VoteRecord> ghostYes = votes.stream()
            .filter(VoteRecord::consumedDeadYes).filter(VoteRecord::effectiveYes).toList();
        boolean simple = !outcome.thresholdBypassed() && outcome.qualificationBlocks().isEmpty()
            && outcome.placementScore() == outcome.yesVotes();
        Set<GameTerm> terms = Set.of(GameTerm.EFFECTIVE_VOTE, GameTerm.PASSING_THRESHOLD, GameTerm.NOMINATION);
        if (outcome.thresholdBypassed() || !outcome.qualificationBlocks().isEmpty()
                || outcome.placementScore() != outcome.yesVotes()) {
            var nomination = index.requireNomination(outcome.nominationId());
            String hint = format.player(nomination.nominator()) + " nominated " + format.player(nomination.nominee()) + ". "
                + (outcome.thresholdBypassed() ? "The nomination bypassed the passing threshold."
                    : !outcome.qualificationBlocks().isEmpty()
                        ? outcome.qualificationBlocks().stream().map(block ->
                            QualificationNarrativeFormatter.describeBlock(format, block, nomination.nominee()))
                            .collect(java.util.stream.Collectors.joining(" "))
                    : "The nomination used a placement score different from its effective YES total.");
            threads.add(new StoryThread(StoryThread.Kind.VOTE_QUALIFICATION, StoryThread.Relationship.EXPLANATORY,
                StoryThread.Importance.NOTABLE, List.of(fact.id()), hint, terms));
        }
        if (!outcome.qualified()) return;
        if (!ghostYes.isEmpty() && simple) {
            boolean stillQualifies = VoteCounterfactuals.wouldQualifyWithout(ghostYes, outcome).orElseThrow();
            String names = JournalFormatter.join(ghostYes.stream().map(vote -> format.player(vote.voter())).toList());
            String hint = names + " spent a ghost YES on " + format.player(outcome.nominee()) + "'s nomination, "
                + (stillQualifies ? "but it would still have qualified without it." : "and ghost voting was required for qualification.");
            threads.add(new StoryThread(StoryThread.Kind.GHOST_VOTE,
                stillQualifies ? StoryThread.Relationship.COINCIDENCE : StoryThread.Relationship.CAUSAL,
                stillQualifies ? StoryThread.Importance.NOTABLE : StoryThread.Importance.TURNING_POINT,
                java.util.stream.Stream.concat(java.util.stream.Stream.of(fact.id()), ghostYes.stream().map(index::requireId)).toList(),
                hint, terms));
        } else if (simple && outcome.scoreRequiredForBoard() != null && outcome.yesVotes() == outcome.scoreRequiredForBoard()) {
            boolean executed = ledger.deaths().stream().anyMatch(death -> death.round() == outcome.round()
                && death.victim().equals(outcome.nominee()) && death.cause() == net.methanium.veiled.game.DeathCause.EXECUTION)
                && ledger.nominations().stream().anyMatch(value -> value.nominationId() == outcome.nominationId())
                && ledger.executions().stream().anyMatch(value -> value.round() == outcome.round()
                    && value.player().equals(outcome.nominee()));
            if (executed) return;
            threads.add(new StoryThread(StoryThread.Kind.VOTE_QUALIFICATION,
                StoryThread.Relationship.CAUSAL, StoryThread.Importance.TURNING_POINT,
                List.of(fact.id()), format.player(outcome.nominee()) + " qualified with exactly "
                    + outcome.yesVotes() + " effective YES votes.", terms));
        } else if (simple && outcome.scoreRequiredForBoard() != null && outcome.scoreRequiredForBoard() > outcome.requiredVotes()) {
            threads.add(new StoryThread(StoryThread.Kind.VOTE_QUALIFICATION, StoryThread.Relationship.EXPLANATORY,
                StoryThread.Importance.NOTABLE, List.of(fact.id()), format.player(outcome.nominee())
                    + "'s nomination qualified against an existing execution-board placement score.",
                Set.of(GameTerm.NOMINATION, GameTerm.EXECUTION_BOARD, GameTerm.PLACEMENT_SCORE)));
        }
    }
}
