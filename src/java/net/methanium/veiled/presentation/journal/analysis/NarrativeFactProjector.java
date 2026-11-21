package net.methanium.veiled.presentation.journal.analysis;

import net.methanium.veiled.presentation.journal.model.*;
import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.information.KnowledgeGrantRecord;
import net.methanium.veiled.game.history.HistoryView;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.NightProtectionRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.role.RoleChangeRecord;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;

final class NarrativeFactProjector {
    private final JournalFormatter format;
    private final NarrativeSourceLabeler labels;
    private final JournalInformationRenderer information;

    NarrativeFactProjector(JournalFormatter format, NarrativeSourceLabeler labels) {
        this.format = format;
        this.labels = labels;
        information = new JournalInformationRenderer(format);
    }

    List<NarrativeFact> project(HistoryView ledger, List<StoryThread> threads) {
        var index = new NarrativeFactIndex(ledger);
        var selected = threads.stream().flatMap(thread -> thread.supportingFacts().stream()).collect(Collectors.toSet());
        return ledger.timeline().stream().filter(fact -> selected.contains(fact.id()))
            .map(fact -> project(index, fact)).flatMap(Optional::stream).toList();
    }

    private Optional<NarrativeFact> project(NarrativeFactIndex index, RecordedFact<?> fact) {
        String description = describe(index, fact.value());
        if (description == null) return Optional.empty();
        return Optional.of(new NarrativeFact(fact.id(), fact.context().round(),
            NarrativeVocabulary.phase(fact.context().phase()), description));
    }

    private String describe(NarrativeFactIndex index, Object value) {
        var causal = CausalFactDescriptions.describe(value, format);
        if (causal != null) return causal.text();
        if (value instanceof Observation observation) return format.player(observation.observer()) + " received "
            + information.render(observation, observation.deliveredValue()) + ".";
        if (value instanceof KnowledgeGrantRecord grant) return format.player(grant.recipient()) + " received "
            + information.render(grant.sourceAbilityId(), grant.entry().value()) + ".";
        if (value instanceof NominationRecord nomination) return format.player(nomination.nominator())
            + " nominated " + format.player(nomination.nominee()) + ".";
        if (value instanceof VoteRecord vote) {
            var nomination = index.requireNomination(vote.nominationId());
            return format.player(vote.voter())
                + (vote.effectiveYes() ? " cast an effective YES vote" : " did not cast an effective YES vote")
                + " on the nomination by " + format.player(nomination.nominator()) + " of "
                + format.player(nomination.nominee()) + "."
                + (vote.consumedDeadYes() ? " Their ghost vote was spent." : "");
        }
        if (value instanceof VoteOutcomeRecord vote) {
            var nomination = index.requireNomination(vote.nominationId());
            StringBuilder description = new StringBuilder(format.player(nomination.nominator()))
                .append(" nominated ").append(format.player(nomination.nominee())).append(". The nomination")
                .append(vote.qualified() ? " qualified" : " did not qualify")
                .append(" with ").append(vote.yesVotes()).append(" effective YES votes.");
            for (var block : vote.qualificationBlocks()) description.append(' ').append(
                QualificationNarrativeFormatter.describeBlock(format, block, nomination.nominee()));
            return description.toString();
        }
        if (value instanceof ExecutionRecord execution) {
            String player = format.player(execution.player());
            if (execution.died() && execution.round() != execution.origin().round()) {
                var ballot = execution.origin().ballot();
                String origin = ballot == null ? "an earlier execution attempt"
                    : "ballot " + ballot.nominationId() + " in round " + ballot.round();
                return player + " was executed in round " + execution.round() + " after a delay. The execution originated with " + origin + ".";
            }
            return player + (execution.died() ? " was executed." : " survived an execution attempt.");
        }
        if (value instanceof DeathRecord death) return format.player(death.victim()) + " died from "
            + NarrativeVocabulary.deathCause(death.cause()) + ".";
        if (value instanceof RoleChangeRecord change) return format.player(change.player()) + " changed from "
            + format.role(change.previousRole()) + " to " + format.role(change.newRole()) + ".";
        if (value instanceof NightProtectionRecord protection) return format.player(protection.actor())
            + " protected " + format.player(protection.target()) + " through " + labels.effect(protection.abilityId()) + ".";
        if (value instanceof NightLethalAttemptRecord attempt) return format.player(attempt.actor())
            + " targeted " + format.player(attempt.target()) + " with " + labels.effect(attempt.abilityId()) + ".";
        if (value instanceof NightStatusApplicationRecord status) {
            String name = NarrativeStatusCausality.statusName(status.statusId());
            if (name == null) return null;
            return format.player(status.actor()) + " applied a " + name + " to " + format.player(status.target()) + ".";
        }
        if (value instanceof MatchOutcomeRecord outcome) return "Victory was evaluated after fact #"
            + outcome.evaluatedAfterFactId() + "."
            + (outcome.outcome().reasonTranslationKey() == null ? "" : " "
                + EnglishCatalog.plainText(outcome.outcome().reasonTranslationKey()));
        return null;
    }
}
