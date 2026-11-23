package net.methanium.veiled.presentation.journal.analysis;

import net.methanium.veiled.presentation.journal.model.*;
import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.grimoire.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.presentation.text.GameTerm;

import net.methanium.veiled.game.history.HistoryView;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.history.role.RoleChangeRecord;
import net.methanium.veiled.game.history.life.NightProtectionRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.meeting.QualificationBlockRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Comparator;
import java.util.UUID;

public final class PostGameNarrativeAnalyzer {
    private final JournalFormatter format;
    private final NarrativeSourceLabeler labels;

    public PostGameNarrativeAnalyzer(JournalFormatter format) { this(format, null); }

    PostGameNarrativeAnalyzer(JournalFormatter format, NarrativeSourceLabeler labels) {
        this.format = format;
        this.labels = labels;
    }

    public List<StoryThread> analyze(HistoryView ledger) {
        List<StoryThread> threads = new ArrayList<>();
        var index = new NarrativeFactIndex(ledger);
        var deaths = new NarrativeDeathAnalyzer(format, labels);
        var information = new JournalInformationRenderer(format);
        var blockedOutcomeIds = new java.util.HashSet<Long>();
        var advocateThreads = advocateBlockThreads(ledger, index, blockedOutcomeIds);
        threads.addAll(List.of(advocateThreads));
        var outcomesByBoundary = ledger.outcome().filter(outcome -> outcome.evaluatedAfterFactId() > 0)
            .map(outcome -> Map.entry(outcome.evaluatedAfterFactId(), outcome)).stream()
            .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        for (RecordedFact<?> fact : ledger.timeline()) {
            var causal = CausalFactDescriptions.describe(fact.value(), format);
            if (causal != null) {
                threads.add(new StoryThread(causal.kind(), StoryThread.Relationship.CAUSAL,
                    StoryThread.Importance.NOTABLE, List.of(fact.id()), causal.text(), causal.terms()));
                continue;
            }
            if (fact.value() instanceof Observation observation) {
                var changed = observation.provenance().registrations().stream()
                    .filter(net.methanium.veiled.game.knowledge.information.registration.RegistrationResolution::changed).toList();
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
                if (blockedOutcomeIds.contains(fact.id())) continue;
                analyzeVote(ledger, index, fact, vote, threads);
            } else if (fact.value() instanceof DeathRecord death) {
                StoryThread deathThread = deaths.analyze(ledger, index, fact, death);
                var boundaryOutcome = outcomesByBoundary.get(fact.id());
                if (boundaryOutcome == null) threads.add(deathThread);
                else {
                    var living = boundaryOutcome.players().stream().filter(state -> state.alive())
                        .map(state -> format.player(state.player()) + (state.actualRole() == null ? ""
                            : " (" + format.role(state.actualRole().roleId()) + ")"))
                        .collect(java.util.stream.Collectors.joining(", "));
                    String outcomeText = " Victory was evaluated immediately after this death. The living players were "
                        + living + ". " + (boundaryOutcome.outcome().winningTeam() == net.methanium.veiled.game.content.role.definition.Team.BAD
                            ? "The recorded Evil victory condition was satisfied."
                            : format.team(boundaryOutcome.outcome().winningTeam()) + " won.")
                        + (boundaryOutcome.outcome().reasonTranslationKey() == null ? ""
                            : " " + EnglishCatalog.plainText(boundaryOutcome.outcome().reasonTranslationKey()));
                    threads.add(new StoryThread(StoryThread.Kind.NIGHT_DEATH,
                        StoryThread.Relationship.OUTCOME_BOUNDARY, StoryThread.Importance.TURNING_POINT,
                        "Final death triggers victory", List.of(fact.id(), index.requireId(boundaryOutcome)),
                        deathThread.narratorHint() + " " + outcomeText,
                        deathThread.terminology()));
                }
            } else if (fact.value() instanceof RoleChangeRecord change) {
                threads.add(new StoryThread(StoryThread.Kind.ROLE_CHANGE, StoryThread.Relationship.CAUSAL,
                    StoryThread.Importance.NOTABLE, List.of(fact.id()), format.player(change.player()) + " changed from "
                        + format.role(change.previousRole()) + " to " + format.role(change.newRole()) + "."));
            } else if (fact.value() instanceof NightProtectionRecord protection) {
                threads.add(new StoryThread(StoryThread.Kind.PROTECTION, StoryThread.Relationship.EXPLANATORY,
                    StoryThread.Importance.NOTABLE, List.of(fact.id()), format.player(protection.target())
                        + " received protection from " + format.player(protection.actor()) + ".", Set.of(GameTerm.SAFE)));
            } else if (fact.value() instanceof MatchOutcomeRecord outcome) {
                if (outcome.evaluatedAfterFactId() > 0
                        && index.requireFact(outcome.evaluatedAfterFactId()).value() instanceof DeathRecord) continue;
                threads.add(new StoryThread(StoryThread.Kind.OUTCOME, StoryThread.Relationship.OUTCOME_BOUNDARY,
                    StoryThread.Importance.TURNING_POINT, List.of(fact.id()), "Victory was evaluated after fact #"
                        + outcome.evaluatedAfterFactId() + " and awarded "
                        + (outcome.outcome().winningTeam() == net.methanium.veiled.game.content.role.definition.Team.BAD ? "Evil"
                            : format.team(outcome.outcome().winningTeam())) + " the win."
                        + (outcome.outcome().reasonTranslationKey() == null ? "" : " "
                            + EnglishCatalog.plainText(outcome.outcome().reasonTranslationKey()))));
            }
        }
        threads.addAll(contextualInformationThreads(ledger, index));
        return List.copyOf(threads);
    }

    private List<StoryThread> contextualInformationThreads(HistoryView ledger, NarrativeFactIndex index) {
        List<StoryThread> result = new ArrayList<>();
        var observations = ledger.timeline().stream().filter(fact -> fact.value() instanceof Observation)
            .map(fact -> (Observation) fact.value()).toList();
        for (var attempt : ledger.lethalAttempts()) {
            long actionId = index.requireId(attempt);
            var priorInformation = observations.stream()
                .filter(observation -> observation.observer().equals(attempt.actor()))
                .filter(observation -> identifiedPlayers(observation.deliveredValue()).contains(attempt.target()))
                .filter(observation -> index.requireId(observation) < actionId)
                .min(Comparator.comparingLong(index::requireId)).orElse(null);
            if (priorInformation == null) continue;
            var link = index.lethalDeath(actionId).orElse(null);
            var death = link == null ? null : (DeathRecord) index.requireFact(link.value().deathFactId()).value();
            String deathText = death == null ? "." : ". That attack contributed to the death of "
                + format.player(death.victim()) + ".";
            var supportingFacts = new ArrayList<>(List.of(index.requireId(priorInformation), actionId));
            if (link != null) {
                supportingFacts.add(link.value().deathFactId());
                supportingFacts.add(link.id());
            }
            String text = format.player(attempt.actor()) + " had earlier received "
                + new JournalInformationRenderer(format).render(priorInformation, priorInformation.deliveredValue())
                + ". Later, " + format.player(attempt.actor()) + " targeted "
                + format.player(attempt.target()) + " with " + EnglishCatalog.abilityName(attempt.abilityId()) + deathText;
            result.add(new StoryThread(StoryThread.Kind.INFORMATION_INTERACTION, StoryThread.Relationship.CONTEXTUAL,
                StoryThread.Importance.NOTABLE, "Earlier information and a later lethal action",
                supportingFacts, text, death == null ? Set.of(GameTerm.ACTIVE_NIGHT_ABILITY)
                    : Set.of(GameTerm.ACTIVE_NIGHT_ABILITY, GameTerm.DEAD)));
        }
        for (var nomination : ledger.nominations()) {
            var execution = ledger.executions().stream().filter(value -> value.died())
                .filter(value -> value.player().equals(nomination.nominee())
                    && new net.methanium.veiled.game.history.meeting.BallotRef(nomination.round(), nomination.nominationId())
                        .equals(value.origin().ballot()))
                .findFirst().orElse(null);
            if (execution == null) continue;
            var priorInformation = observations.stream().filter(observation -> observation.observer().equals(nomination.nominator()))
                .filter(observation -> identifiedPlayers(observation.deliveredValue()).contains(nomination.nominee()))
                .filter(observation -> index.requireId(observation) < index.requireId(nomination))
                .min(Comparator.comparingLong(index::requireId)).orElse(null);
            if (priorInformation == null) continue;
            String text = format.player(nomination.nominator()) + " had earlier received "
                + new JournalInformationRenderer(format).render(priorInformation, priorInformation.deliveredValue())
                + ". Later, " + format.player(nomination.nominator()) + " nominated "
                + format.player(nomination.nominee()) + ", who was executed. The ledger does not record why the nomination was made.";
            result.add(new StoryThread(StoryThread.Kind.INFORMATION_INTERACTION, StoryThread.Relationship.CONTEXTUAL,
                StoryThread.Importance.NOTABLE, "Earlier information and an executed nominee",
                List.of(index.requireId(priorInformation), index.requireId(nomination), index.requireId(execution)), text,
                Set.of(GameTerm.NOMINATION, GameTerm.EXECUTION)));
        }
        return result;
    }

    private Set<UUID> identifiedPlayers(net.methanium.veiled.game.knowledge.information.value.InformationValue value) {
        return switch (value.type()) {
            case PLAYER -> Set.of(value.player());
            case PLAYERS -> Set.copyOf(value.players());
            case PLAYER_ROLE_PAIRS -> value.playerRoles().stream().map(
                net.methanium.veiled.game.knowledge.information.value.PlayerRoleValue::player)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
            case GRIMOIRE -> value.grimoire().stream()
                .map(net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry::player)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
            default -> Set.of();
        };
    }

    private StoryThread[] advocateBlockThreads(HistoryView ledger, NarrativeFactIndex index, Set<Long> handledOutcomes) {
        record Key(UUID source, UUID nominee, String rule) {}
        record Context(NominationRecord nomination, VoteOutcomeRecord outcome, QualificationBlockRecord block,
                NightStatusApplicationRecord application, VoteRecord vote, long outcomeFactId) {}
        Map<Key, List<Context>> grouped = new LinkedHashMap<>();
        for (var fact : ledger.timeline()) {
            if (!(fact.value() instanceof VoteOutcomeRecord outcome)) continue;
            var nomination = ledger.nominations().stream().filter(value -> value.nominationId() == outcome.nominationId())
                .findFirst().orElse(null);
            if (nomination == null) continue;
            for (var block : outcome.qualificationBlocks()) {
                if (!block.ruleId().equals("advocate_requires_base_yes")) continue;
                var application = index.statusApplication(block, nomination.nominee()).orElseThrow(() ->
                    new IllegalStateException("Advocate block has no matching status application"));
                var vote = index.vote(outcome.nominationId(), block.sourceActor()).orElseThrow(() ->
                    new IllegalStateException("Advocate block has no recorded source vote"));
                if (vote.baseYes()) throw new IllegalStateException("Advocate block exists despite base YES");
                grouped.computeIfAbsent(new Key(block.sourceActor(), nomination.nominee(), block.ruleId()),
                    ignored -> new ArrayList<>()).add(new Context(nomination, outcome, block, application, vote, fact.id()));
            }
        }
        List<StoryThread> result = new ArrayList<>();
        for (var entry : grouped.entrySet()) {
            var series = entry.getValue().stream().sorted(Comparator.comparingLong(Context::outcomeFactId)).toList();
            series.forEach(context -> handledOutcomes.add(context.outcomeFactId()));
            var supporting = new ArrayList<Long>();
            var first = series.getFirst();
            var hint = new StringBuilder(format.player(first.nomination().nominator())).append(" nominated ")
                .append(format.player(first.nomination().nominee())).append(". ")
                .append(format.player(first.block().sourceActor())).append(" had protected ")
                .append(format.player(first.nomination().nominee())).append(" with Advocate protection. ");
            for (int i = 0; i < series.size(); i++) {
                var context = series.get(i);
                if (i > 0) {
                    long appliedId = index.requireId(context.application());
                    ledger.deaths().stream().filter(death -> death.victim().equals(context.block().sourceActor()))
                        .filter(death -> index.requireId(death) > appliedId && index.requireId(death) < context.outcomeFactId())
                        .findFirst().ifPresent(death -> {
                            supporting.add(index.requireId(death));
                            hint.append(format.player(context.block().sourceActor()))
                                .append(" died after selecting protection, but that protection remained active. ");
                        });
                    hint.append(format.player(context.nomination().nominator())).append(" later nominated ")
                        .append(format.player(context.nomination().nominee())).append(". ");
                }
                supporting.add(index.requireId(context.application()));
                supporting.add(index.requireId(context.nomination()));
                supporting.add(index.requireId(context.vote()));
                supporting.add(context.outcomeFactId());
                hint.append("The vote recorded ").append(context.outcome().yesVotes())
                    .append(" effective YES votes, but ").append(format.player(context.block().sourceActor()))
                    .append(" did not cast the required valid base YES vote, so the nomination could not qualify.");
                if (i + 1 < series.size()) hint.append(' ');
            }
            result.add(new StoryThread(StoryThread.Kind.VOTE_QUALIFICATION, StoryThread.Relationship.CAUSAL,
                series.size() > 1 ? StoryThread.Importance.TURNING_POINT : StoryThread.Importance.NOTABLE,
                "Advocate protection blocks " + series.size() + " nomination" + (series.size() == 1 ? "" : "s"),
                supporting.stream().distinct().toList(), hint.toString(),
                Set.of(GameTerm.NOMINATION, GameTerm.BASE_VOTE, GameTerm.EFFECTIVE_VOTE, GameTerm.EXECUTION_BOARD)));
        }
        return result.toArray(StoryThread[]::new);
    }

    private void analyzeVote(HistoryView ledger, NarrativeFactIndex index, RecordedFact<?> fact, VoteOutcomeRecord outcome,
            List<StoryThread> threads) {
        List<VoteRecord> votes = ledger.votes().stream()
            .filter(vote -> vote.nominationId() == outcome.nominationId()).toList();
        List<VoteRecord> ghostYes = votes.stream()
            .filter(VoteRecord::consumedDeadYes).filter(VoteRecord::effectiveYes).toList();
        boolean simple = !outcome.thresholdBypassed() && outcome.qualificationBlocks().isEmpty()
            && outcome.placementScore() == outcome.yesVotes();
        Set<GameTerm> terms = Set.of(GameTerm.EFFECTIVE_VOTE, GameTerm.PASSING_THRESHOLD, GameTerm.NOMINATION);
        if (outcome.rejectionReason() != null || outcome.thresholdBypassed()
                || !outcome.qualificationBlocks().isEmpty() || outcome.placementScore() != outcome.yesVotes()) {
            var nomination = index.requireNomination(outcome.nominationId());
            String hint = format.player(nomination.nominator()) + " nominated " + format.player(nomination.nominee()) + ". "
                + (outcome.rejectionReason() != null ? switch (outcome.rejectionReason()) {
                    case NOMINEE_NOT_LIVING -> "The nominee was no longer living.";
                    case PASSING_THRESHOLD_NOT_MET -> "The vote did not reach the passing threshold.";
                    case QUALIFICATION_BLOCKED -> "A qualification rule blocked the nomination.";
                    case ALREADY_ON_BOARD -> "The nominee was already on the Execution Board.";
                    case PLACEMENT_SCORE_TOO_LOW -> "The placement score was below the board's required score.";
                } : outcome.thresholdBypassed() ? "The nomination bypassed the passing threshold."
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
            var nomination = index.requireNomination(outcome.nominationId());
            String names = JournalFormatter.join(ghostYes.stream().map(vote -> format.player(vote.voter())).toList());
            String hint = names + " spent a ghost YES on the nomination by " + format.player(nomination.nominator())
                + " of " + format.player(nomination.nominee()) + ", "
                + (stillQualifies ? "but it would still have qualified without it." : "and ghost voting was required for qualification.");
            threads.add(new StoryThread(StoryThread.Kind.GHOST_VOTE,
                stillQualifies ? StoryThread.Relationship.COINCIDENCE : StoryThread.Relationship.CAUSAL,
                stillQualifies ? StoryThread.Importance.NOTABLE : StoryThread.Importance.TURNING_POINT,
                java.util.stream.Stream.concat(java.util.stream.Stream.of(fact.id()), ghostYes.stream().map(index::requireId)).toList(),
                hint, terms));
        } else if (simple && outcome.scoreRequiredForBoard() != null && outcome.yesVotes() == outcome.scoreRequiredForBoard()) {
            boolean executed = ledger.executions().stream().filter(value -> value.died())
                .anyMatch(value -> value.player().equals(outcome.nominee())
                    && new net.methanium.veiled.game.history.meeting.BallotRef(outcome.round(), outcome.nominationId())
                        .equals(value.origin().ballot()));
            if (executed) return;
            threads.add(new StoryThread(StoryThread.Kind.VOTE_QUALIFICATION,
                StoryThread.Relationship.CAUSAL, StoryThread.Importance.TURNING_POINT,
                List.of(fact.id()), format.player(index.requireNomination(outcome.nominationId()).nominator())
                    + "'s nomination of " + format.player(outcome.nominee()) + " qualified with exactly "
                    + outcome.yesVotes() + " effective YES votes.", terms));
        } else if (simple && outcome.scoreRequiredForBoard() != null && outcome.scoreRequiredForBoard() > outcome.requiredVotes()) {
            threads.add(new StoryThread(StoryThread.Kind.VOTE_QUALIFICATION, StoryThread.Relationship.EXPLANATORY,
                StoryThread.Importance.NOTABLE, List.of(fact.id()), format.player(index.requireNomination(outcome.nominationId()).nominator())
                    + "'s nomination of " + format.player(outcome.nominee())
                    + " qualified against an existing execution-board placement score.",
                Set.of(GameTerm.NOMINATION, GameTerm.EXECUTION_BOARD, GameTerm.PLACEMENT_SCORE)));
        }
    }
}
