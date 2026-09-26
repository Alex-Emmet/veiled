package net.methanium.veiled.journal;

import java.util.ArrayList;
import java.util.List;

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

    public PostGameNarrativeAnalyzer(JournalFormatter format) { this.format = format; }

    public List<StoryThread> analyze(MatchLedger ledger) {
        List<StoryThread> threads = new ArrayList<>();
        for (RecordedFact<?> fact : ledger.timeline()) {
            if (fact.value() instanceof Observation observation) {
                var changed = observation.provenance().registrations().stream()
                    .filter(net.methanium.veiled.game.information.registration.RegistrationResolution::changed).toList();
                boolean distorted = !observation.mechanicalValue().equals(observation.deliveredValue());
                if (changed.isEmpty() && !observation.unreliable()) continue;
                StringBuilder hint = new StringBuilder(format.player(observation.observer()))
                    .append(" received ").append(format.informationValue(observation.deliveredValue())).append('.');
                for (var registration : changed) {
                    hint.append(' ').append(format.player(registration.subject())).append(" was actually ")
                        .append(format.role(registration.actualIdentity().roleId())).append(" and registered as ")
                        .append(format.role(registration.registeredIdentity().roleId())).append(" for this query.");
                }
                if (distorted) hint.append(" The undistorted mechanical result was ")
                    .append(format.informationValue(observation.mechanicalValue())).append('.');
                if (observation.unreliable()) hint.append(" Information dysfunction applied.");
                threads.add(new StoryThread(StoryThread.Kind.INFORMATION_INTERACTION,
                    StoryThread.Relationship.EXPLANATORY, StoryThread.Importance.NOTABLE, List.of(fact.id()), hint.toString()));
            } else if (fact.value() instanceof VoteOutcomeRecord vote && vote.qualified()) {
                analyzeVote(ledger, fact, vote, threads);
            } else if (fact.value() instanceof DeathRecord death) {
                String sources = death.sources().isEmpty() ? "" : "; recorded source(s): "
                    + JournalFormatter.join(death.sources().stream().map(source -> format.player(source.actor())
                        + " using " + EnglishCatalog.abilityName(source.abilityId())).toList());
                StoryThread.Kind kind = death.cause() == net.methanium.veiled.game.DeathCause.EXECUTION
                    ? StoryThread.Kind.EXECUTION : StoryThread.Kind.NIGHT_DEATH;
                threads.add(new StoryThread(kind, StoryThread.Relationship.EXPLANATORY,
                    StoryThread.Importance.NOTABLE, List.of(fact.id()), format.player(death.victim())
                        + " died from " + death.cause().toString().toLowerCase() + sources + "."));
            } else if (fact.value() instanceof RoleChangeRecord change) {
                threads.add(new StoryThread(StoryThread.Kind.ROLE_CHANGE, StoryThread.Relationship.CAUSAL,
                    StoryThread.Importance.NOTABLE, List.of(fact.id()), format.player(change.player()) + " changed from "
                        + format.role(change.previousRole()) + " to " + format.role(change.newRole()) + "."));
            } else if (fact.value() instanceof NightProtectionRecord protection) {
                threads.add(new StoryThread(StoryThread.Kind.PROTECTION, StoryThread.Relationship.EXPLANATORY,
                    StoryThread.Importance.NOTABLE, List.of(fact.id()), format.player(protection.target())
                        + " received protection from " + format.player(protection.actor()) + "'s "
                        + EnglishCatalog.abilityName(protection.abilityId()) + " effect."));
            } else if (fact.value() instanceof MatchOutcomeRecord outcome) {
                threads.add(new StoryThread(StoryThread.Kind.OUTCOME, StoryThread.Relationship.OUTCOME_BOUNDARY,
                    StoryThread.Importance.TURNING_POINT, List.of(fact.id()), "Victory rule "
                        + outcome.outcome().ruleId() + " evaluated after fact #" + outcome.evaluatedAfterFactId()
                        + " and awarded " + outcome.outcome().winningTeam() + " the win."));
            }
        }
        return List.copyOf(threads);
    }

    private void analyzeVote(MatchLedger ledger, RecordedFact<?> fact, VoteOutcomeRecord outcome,
            List<StoryThread> threads) {
        List<VoteRecord> votes = ledger.votes().stream()
            .filter(vote -> vote.nominationId() == outcome.nominationId()).toList();
        List<VoteRecord> ghostYes = votes.stream()
            .filter(VoteRecord::consumedDeadYes).filter(VoteRecord::effectiveYes).toList();
        boolean simple = !outcome.thresholdBypassed() && outcome.qualificationBlockSources().isEmpty()
            && outcome.placementScore() == outcome.yesVotes();
        if (!ghostYes.isEmpty() && simple) {
            int withoutGhost = outcome.yesVotes() - ghostYes.size();
            int required = Math.max(0, outcome.qualificationScore() - withoutGhost);
            String names = JournalFormatter.join(ghostYes.stream().map(vote -> format.player(vote.voter())).toList());
            String hint = names + " spent a ghost YES on " + format.player(outcome.nominee()) + "'s nomination, "
                + (required == 0 ? "but it would still have qualified without it." : "and ghost voting was required for qualification.");
            threads.add(new StoryThread(StoryThread.Kind.GHOST_VOTE,
                required == 0 ? StoryThread.Relationship.COINCIDENCE : StoryThread.Relationship.CAUSAL,
                required == 0 ? StoryThread.Importance.NOTABLE : StoryThread.Importance.TURNING_POINT,
                List.of(fact.id()), hint));
        } else if (simple && outcome.yesVotes() == outcome.qualificationScore()) {
            threads.add(new StoryThread(StoryThread.Kind.VOTE_QUALIFICATION,
                StoryThread.Relationship.CAUSAL, StoryThread.Importance.TURNING_POINT,
                List.of(fact.id()), format.player(outcome.nominee()) + " qualified with exactly "
                    + outcome.yesVotes() + " effective YES votes."));
        }
    }
}
