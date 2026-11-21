package net.methanium.veiled.presentation.journal.analysis;

import net.methanium.veiled.presentation.journal.model.*;
import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.mechanics.death.model.*;


import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.history.HistoryView;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.presentation.text.GameTerm;

final class NarrativeDeathAnalyzer {
    private final JournalFormatter format;
    private final NarrativeSourceLabeler labels;

    NarrativeDeathAnalyzer(JournalFormatter format, NarrativeSourceLabeler labels) {
        this.format = format;
        this.labels = labels;
    }

    StoryThread analyze(HistoryView ledger, NarrativeFactIndex index, RecordedFact<?> fact, DeathRecord death) {
        var status = statusTriggeredDeath(ledger, index, fact, death);
        if (status.isPresent()) return status.get();
        if (death.cause() == DeathCause.EXECUTION) {
            var execution = execution(ledger, index, fact, death);
            if (execution.isPresent()) return execution.get();
        }
        List<Long> supporting = new ArrayList<>();
        for (var source : death.sources()) {
            ledger.lethalAttempts().stream()
                .filter(value -> value.round() == death.round() && value.actor().equals(source.actor()))
                .filter(value -> value.target().equals(death.victim()) && value.abilityId().equals(source.abilityId()))
                .filter(value -> index.requireId(value) < fact.id()).reduce((first, second) -> second)
                .ifPresent(value -> supporting.add(index.requireId(value)));
        }
        supporting.add(fact.id());
        String sources = death.sources().isEmpty() ? "" : " Recorded sources: "
            + JournalFormatter.join(death.sources().stream().map(source -> format.player(source.actor()) + " through "
                + (labels == null ? EnglishCatalog.abilityName(source.abilityId()) : labels.effect(source.abilityId()))).toList()) + ".";
        return new StoryThread(death.cause() == DeathCause.EXECUTION ? StoryThread.Kind.EXECUTION : StoryThread.Kind.NIGHT_DEATH,
            supporting.size() > 1 ? StoryThread.Relationship.CAUSAL : StoryThread.Relationship.EXPLANATORY,
            StoryThread.Importance.NOTABLE, supporting,
            format.player(death.victim()) + " died from " + NarrativeVocabulary.deathCause(death.cause()) + "." + sources,
            death.cause() == DeathCause.EXECUTION ? Set.of(GameTerm.EXECUTION) : Set.of(GameTerm.DEAD));
    }

    private Optional<StoryThread> statusTriggeredDeath(HistoryView ledger, NarrativeFactIndex index,
            RecordedFact<?> fact, DeathRecord death) {
        for (var source : death.sources()) {
            var rule = NarrativeStatusCausality.forTrigger(source.abilityId());
            if (rule == null) continue;
            var application = ledger.statusApplications().stream()
                .filter(value -> value.actor().equals(source.actor()) && value.target().equals(death.victim()))
                .filter(value -> value.statusId().equals(rule.statusId()) && index.requireId(value) < fact.id())
                .reduce((first, second) -> second);
            if (application.isEmpty()) continue;
            var thread = switch (rule.triggerKind()) {
                case QUALIFIED_EFFECTIVE_YES -> voteTriggeredDeath(ledger, index, fact, death, application.get(), rule);
                case NOMINATION -> nominationTriggeredDeath(ledger, index, fact, death, application.get(), rule);
            };
            if (thread.isPresent()) return thread;
        }
        return Optional.empty();
    }

    private Optional<StoryThread> voteTriggeredDeath(HistoryView ledger, NarrativeFactIndex index,
            RecordedFact<?> fact, DeathRecord death, NightStatusApplicationRecord application,
            NarrativeStatusCausality.Rule rule) {
        var activeNomination = ledger.nominations().stream()
            .filter(value -> value.round() == death.round() && index.requireId(value) < fact.id())
            .filter(value -> index.requireId(value) > index.requireId(application))
            .reduce((first, second) -> second);
        for (VoteRecord vote : ledger.votes()) {
            if (vote.round() != death.round() || !vote.voter().equals(death.victim()) || !vote.effectiveYes()) continue;
            if (index.requireId(vote) <= index.requireId(application)) continue;
            // Completed votes are recorded after vote-progress effects, including deaths.
            if (activeNomination.isPresent()) {
                if (vote.nominationId() != activeNomination.get().nominationId()) continue;
            } else if (index.requireId(vote) >= fact.id()) continue;
            var outcome = ledger.voteOutcomes().stream()
                .filter(value -> value.nominationId() == vote.nominationId() && value.round() == vote.round())
                .filter(value -> value.nominee().equals(vote.nominee()) && value.qualified())
                .findFirst();
            if (outcome.isEmpty()) continue;
            var result = outcome.get();
            StringBuilder hint = setup(application, death, rule).append(" They cast an effective YES vote on ")
                .append(format.player(activeNomination.map(value -> value.nominator()).orElse(vote.voter())))
                .append("'s nomination of ").append(format.player(vote.nominee()))
                .append(", which qualified and triggered the curse's death.");
            VoteCounterfactuals.wouldQualifyWithout(vote, result).ifPresent(stillQualifies -> hint.append(stillQualifies
                ? " The nomination would still have qualified without that vote."
                : " That vote was required for the nomination to qualify."));
            List<Long> supporting = new ArrayList<>(List.of(index.requireId(application), index.requireId(vote),
                index.requireId(result), fact.id()));
            activeNomination.ifPresent(value -> supporting.add(index.requireId(value)));
            return Optional.of(new StoryThread(StoryThread.Kind.NIGHT_DEATH, StoryThread.Relationship.CAUSAL,
                StoryThread.Importance.TURNING_POINT,
                supporting,
                hint.toString(), rule.terminology()));
        }
        return Optional.empty();
    }

    private Optional<StoryThread> nominationTriggeredDeath(HistoryView ledger, NarrativeFactIndex index,
            RecordedFact<?> fact, DeathRecord death, NightStatusApplicationRecord application,
            NarrativeStatusCausality.Rule rule) {
        var nomination = ledger.nominations().stream()
            .filter(value -> value.round() == death.round() && value.nominator().equals(death.victim()))
            .filter(value -> index.requireId(value) > index.requireId(application) && index.requireId(value) < fact.id())
            .reduce((first, second) -> second);
        return nomination.map(value -> new StoryThread(StoryThread.Kind.NIGHT_DEATH, StoryThread.Relationship.CAUSAL,
            StoryThread.Importance.TURNING_POINT, List.of(index.requireId(application), index.requireId(value), fact.id()),
            setup(application, death, rule).append(" They nominated ").append(format.player(value.nominee()))
                .append(", triggering the curse and their death.").toString(), rule.terminology()));
    }

    private StringBuilder setup(NightStatusApplicationRecord application, DeathRecord death, NarrativeStatusCausality.Rule rule) {
        return new StringBuilder(format.player(application.actor())).append(" applied a ").append(rule.displayName())
            .append(" to ").append(format.player(death.victim())).append('.');
    }

    private Optional<StoryThread> execution(HistoryView ledger, NarrativeFactIndex index, RecordedFact<?> fact, DeathRecord death) {
        var execution = ledger.executions().stream()
            .filter(value -> value.player().equals(death.victim()) && value.round() == death.round())
            .filter(value -> death.batchId() < 0 || value.deathBatchId() == death.batchId()).findFirst();
        var ballot = execution.map(value -> value.origin().ballot()).orElse(null);
        if (ballot == null) return Optional.empty();

        var outcome = ledger.voteOutcomes().stream()
            .filter(value -> value.round() == ballot.round() && value.nominationId() == ballot.nominationId() && value.qualified())
            .filter(value -> index.requireId(value) < fact.id()).findFirst();
        if (outcome.isEmpty()) return Optional.empty();

        var vote = outcome.get();
        var nomination = ledger.nominations().stream()
            .filter(value -> value.nominationId() == ballot.nominationId() && value.round() == ballot.round()).findFirst();
        if (nomination.isEmpty()) return Optional.empty();
        List<Long> supporting = new ArrayList<>(List.of(index.requireId(nomination.get()), index.requireId(vote),
            index.requireId(execution.get()), fact.id()));
        String hint = format.player(nomination.get().nominator()) + " nominated " + format.player(nomination.get().nominee())
            + ". The nomination qualified, and " + format.player(death.victim()) + " was later executed.";
        if (execution.get().origin().round() != death.round())
            hint += " The execution settled in round " + death.round() + ".";
        if (!vote.thresholdBypassed() && vote.scoreRequiredForBoard() != null
                && vote.yesVotes() == vote.scoreRequiredForBoard())
            hint += " The vote reached the threshold exactly.";
        return Optional.of(new StoryThread(StoryThread.Kind.EXECUTION, StoryThread.Relationship.CAUSAL,
            StoryThread.Importance.TURNING_POINT, supporting, hint,
            Set.of(GameTerm.NOMINATION, GameTerm.EXECUTION, GameTerm.EXECUTION_BOARD, GameTerm.PASSING_THRESHOLD)));
    }
}
