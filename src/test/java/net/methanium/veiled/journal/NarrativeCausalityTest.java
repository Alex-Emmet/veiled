package net.methanium.veiled.journal;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.death.*;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.role.*;
import org.junit.jupiter.api.Test;

class NarrativeCausalityTest {
    private final UUID actor = UUID.randomUUID();
    private final UUID victim = UUID.randomUUID();
    private final UUID nominee = UUID.randomUUID();
    private final JournalFormatter format = new JournalFormatter(Map.of(actor, "Alice", victim, "Bob", nominee, "Carol"));

    @Test
    void voteCurseConnectsApplicationVoteOutcomeAndDeath() {
        var ledger = voteCurseLedger(4, 3, false, false);
        var thread = deathThread(ledger);
        assertEquals(StoryThread.Relationship.CAUSAL, thread.relationship());
        assertTrue(thread.supportingFacts().containsAll(List.of(1L, 2L, 3L, 4L)));
        assertTrue(thread.narratorHint().contains("would still have qualified without that vote"));
    }

    @Test
    void requiredVoteCounterfactualUsesRecordedArithmetic() {
        var thread = deathThread(voteCurseLedger(3, 3, false, false));
        assertTrue(thread.narratorHint().contains("That vote was required for the nomination to qualify"));
    }

    @Test
    void bypassedThresholdDoesNotInventCounterfactual() {
        var ledger = voteCurseLedger(3, 3, true, false);
        var thread = deathThread(ledger);
        assertEquals(StoryThread.Relationship.CAUSAL, thread.relationship());
        assertFalse(thread.narratorHint().contains("without that vote"));
        assertFalse(thread.narratorHint().contains("That vote was required"));
        assertTrue(VoteCounterfactuals.wouldQualifyWithout(ledger.votes().getFirst(), ledger.voteOutcomes().getFirst()).isEmpty());
    }

    @Test
    void differentNominationDoesNotEstablishVoteCausality() {
        var thread = deathThread(voteCurseLedger(4, 3, false, true));
        assertEquals(StoryThread.Relationship.EXPLANATORY, thread.relationship());
        assertEquals(List.of(4L), thread.supportingFacts());
    }

    @Test
    void voteRecordedAfterDeathUsesTheActiveNomination() {
        var ledger = new MatchLedger();
        status(ledger, "vote_curse");
        ledger.nomination(new NominationRecord(1, 2, actor, nominee, 7));
        death(ledger, "vote_curse_trigger");
        ledger.vote(vote());
        ledger.voteOutcome(1, 7, 4, nominee, List.of(victim), List.of(victim), 4, 3, 3, true, 4, false, List.of());
        var thread = deathThread(ledger);
        assertEquals(StoryThread.Relationship.CAUSAL, thread.relationship());
        assertTrue(thread.supportingFacts().containsAll(List.of(1L, 2L, 3L, 4L, 5L)));
    }

    @Test
    void witchCurseConnectsTheCursedPlayersNomination() {
        var ledger = new MatchLedger();
        status(ledger, "witch_curse");
        ledger.nomination(new NominationRecord(1, 2, victim, nominee, 7));
        death(ledger, "witch_trigger");
        var thread = deathThread(ledger);
        assertEquals(StoryThread.Relationship.CAUSAL, thread.relationship());
        assertEquals(List.of(1L, 2L, 3L), thread.supportingFacts());
        assertTrue(thread.narratorHint().contains("They nominated Carol"));
    }

    @Test
    void executionIncludesNominationAndExactThresholdContext() {
        var ledger = new MatchLedger();
        ledger.nomination(new NominationRecord(1, 1, actor, victim, 7));
        ledger.voteOutcome(1, 7, 2, victim, List.of(), List.of(), 3, 3, 3, true, 3, false, List.of());
        ledger.death(new DeathRecord(victim, DeathCause.EXECUTION, 1, MatchPhase.MEETING, List.of()));
        ledger.execution(new ExecutionRecord(1, 4, victim));
        var threads = new PostGameNarrativeAnalyzer(format).analyze(ledger);
        assertEquals(1, threads.size());
        assertEquals(StoryThread.Kind.EXECUTION, threads.getFirst().kind());
        assertTrue(threads.getFirst().supportingFacts().containsAll(List.of(1L, 2L, 3L, 4L)));
        assertTrue(threads.getFirst().narratorHint().contains("The vote reached the threshold exactly"));
    }

    @Test
    void routineVotesAndUnsupportedRecordsAreNotProjected() {
        var ledger = new MatchLedger();
        ledger.voteOutcome(1, 7, 2, nominee, List.of(), List.of(), 6, 3, 3, true, 6, false, List.of());
        ledger.abilityDecision(new FactContext(1, MatchPhase.NIGHT_SELECTION, 3), new AbilityDecisionRecord(actor,
            UUID.randomUUID(), "untranslated_internal_ability", AbilityDecisionRecord.DecisionKind.PASSED, null));
        assertTrue(new PostGameNarrativeAnalyzer(format).analyze(ledger).isEmpty());
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var content = net.methanium.veiled.game.ContentCatalog.fromRegistries();
        var projector = new NarrativeFactProjector(format, new NarrativeSourceLabeler(content, List.of(), format));
        var thread = new StoryThread(StoryThread.Kind.PROTECTION, StoryThread.Importance.NOTABLE, List.of(2L), "Unsupported");
        assertTrue(projector.project(ledger, List.of(thread)).isEmpty());
    }

    @Test
    void equalRecordsKeepSeparateFactIdentities() {
        var ledger = new MatchLedger();
        var first = vote();
        var second = vote();
        assertEquals(first, second);
        ledger.vote(first);
        ledger.vote(second);
        var index = new NarrativeFactIndex(ledger);
        assertEquals(1, index.requireId(first));
        assertEquals(2, index.requireId(second));
    }

    private MatchLedger voteCurseLedger(int yes, int threshold, boolean bypass, boolean mismatchedNomination) {
        var ledger = new MatchLedger();
        status(ledger, "vote_curse");
        ledger.vote(vote());
        ledger.voteOutcome(1, mismatchedNomination ? 8 : 7, 3, nominee, List.of(victim), List.of(victim),
            yes, threshold, threshold, true, yes, bypass, List.of());
        death(ledger, "vote_curse_trigger");
        return ledger;
    }

    private void status(MatchLedger ledger, String statusId) {
        ledger.statusApplication(new NightStatusApplicationRecord(0, 1, actor, UUID.randomUUID(), statusId, victim, statusId));
    }

    private VoteRecord vote() {
        return new VoteRecord(1, 7, nominee, victim, VoteIntent.YES, true, false, true, true, null, null);
    }

    private void death(MatchLedger ledger, String abilityId) {
        ledger.death(new DeathRecord(victim, DeathCause.ABILITY, 1, MatchPhase.MEETING,
            List.of(new DeathSource(actor, abilityId, AttackKind.ABILITY_KILL, Team.BAD, RoleArchetype.ACCOMPLICE))));
    }

    private StoryThread deathThread(MatchLedger ledger) {
        return new PostGameNarrativeAnalyzer(format).analyze(ledger).stream()
            .filter(thread -> thread.kind() == StoryThread.Kind.NIGHT_DEATH).findFirst().orElseThrow();
    }

}
