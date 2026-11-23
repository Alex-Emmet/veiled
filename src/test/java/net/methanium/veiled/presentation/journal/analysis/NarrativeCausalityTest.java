package net.methanium.veiled.presentation.journal.analysis;

import net.methanium.veiled.presentation.journal.model.*;
import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.meeting.QualificationBlockRecord;
import net.methanium.veiled.game.history.meeting.VoteBoardRejectionReason;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.role.PlayerFinalState;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import org.junit.jupiter.api.Test;

class NarrativeCausalityTest {
    private final UUID actor = UUID.randomUUID();
    private final UUID victim = UUID.randomUUID();
    private final UUID nominee = UUID.randomUUID();
    private final JournalFormatter format = new JournalFormatter(Map.of(actor, "Alice", victim, "Bob", nominee, "Carol"));

    @Test
    void repeatedAttacksOnlyUseTheDeathLinkedToThatAttempt() {
        var ledger = new MatchLedger();
        var context = new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 10);
        var sighting = net.methanium.veiled.game.knowledge.information.value.InformationValue.player(victim);
        ledger.observation(context, new net.methanium.veiled.game.knowledge.information.delivery.Observation(
            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.CUSTOM, actor, null,
            sighting, sighting, net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy.ALIVE_ONLY,
            1, MatchPhase.NIGHT_RESOLUTION, "fortune_teller_info", false));
        var ability = UUID.randomUUID();
        long missed = recordAttack(ledger, context, ability);
        var later = new FactContext(2, MatchPhase.NIGHT_RESOLUTION, 20);
        long lethal = recordAttack(ledger, later, ability);
        var deathRecord = new DeathRecord(victim, DeathCause.NIGHT_KILL, 2, MatchPhase.NIGHT_RESOLUTION,
            List.of(new DeathSource(actor, "imp_kill", AttackKind.DEMON_NIGHT_KILL, Team.BAD, RoleArchetype.INSTIGATOR)));
        var death = ledger.death(later, deathRecord);
        ledger.causalFact(later, new net.methanium.veiled.game.history.life.LethalAttemptDeathLink(lethal, death.id(), null));

        var threads = new PostGameNarrativeAnalyzer(format).analyze(ledger).stream()
            .filter(thread -> thread.kind() == StoryThread.Kind.INFORMATION_INTERACTION).toList();
        assertEquals(2, threads.size());
        assertTrue(threads.getFirst().supportingFacts().contains(missed));
        assertFalse(threads.getFirst().supportingFacts().contains(death.id()));
        assertTrue(threads.getLast().supportingFacts().containsAll(List.of(lethal, death.id())));
    }

    private long recordAttack(MatchLedger ledger, FactContext context, UUID ability) {
        return ledger.lethalAttempt(context, new net.methanium.veiled.game.history.life.NightLethalAttemptRecord(
            context.round(), context.tick(), actor, ability, "imp_kill", victim,
            AttackKind.DEMON_NIGHT_KILL, Team.BAD, RoleArchetype.INSTIGATOR)).id();
    }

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
        assertEquals(List.of(5L), thread.supportingFacts());
    }

    @Test
    void voteRecordedAfterDeathUsesTheActiveNomination() {
        var ledger = new MatchLedger();
        status(ledger, "vote_curse");
        ledger.nomination(new NominationRecord(1, 2, actor, nominee, 7));
        death(ledger, "vote_curse_trigger");
        ledger.vote(vote());
        ledger.voteOutcome(1, 7, 4, nominee, List.of(victim), List.of(victim), 4, 3, 3, true, 4, false, List.of(), null);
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
    void delayedExecutionIncludesOriginalNominationAndExactThresholdContext() {
        var ledger = new MatchLedger();
        ledger.nomination(new NominationRecord(1, 1, actor, victim, 7));
        ledger.voteOutcome(1, 7, 2, victim, List.of(), List.of(), 3, 3, 3, true, 3, false, List.of(), null);
        ledger.death(new DeathRecord(victim, DeathCause.EXECUTION, 2, MatchPhase.MEETING, List.of()));
        var ballot = new net.methanium.veiled.game.history.meeting.BallotRef(1, 7L);
        var origin = new net.methanium.veiled.game.history.life.ExecutionOrigin(1, 4, ballot);
        ledger.execution(ExecutionRecord.successfulWithOrigin(2, 4, victim, null, 0L, origin));
        var threads = new PostGameNarrativeAnalyzer(format).analyze(ledger);
        assertEquals(1, threads.size());
        assertEquals(StoryThread.Kind.EXECUTION, threads.getFirst().kind());
        assertTrue(threads.getFirst().supportingFacts().containsAll(List.of(1L, 2L, 3L, 4L)));
        assertTrue(threads.getFirst().narratorHint().contains("The vote reached the threshold exactly"));
        assertTrue(threads.getFirst().narratorHint().contains("settled in round 2"));
    }

    @Test
    void routineVotesAndUnsupportedRecordsAreNotProjected() {
        var ledger = new MatchLedger();
        ledger.voteOutcome(1, 7, 2, nominee, List.of(), List.of(), 6, 3, 3, true, 6, false, List.of(), null);
        ledger.abilityDecision(new FactContext(1, MatchPhase.NIGHT_SELECTION, 3), new AbilityDecisionRecord(actor,
            UUID.randomUUID(), "untranslated_internal_ability", AbilityDecisionRecord.DecisionKind.PASSED, null));
        assertTrue(new PostGameNarrativeAnalyzer(format).analyze(ledger).isEmpty());
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var content = net.methanium.veiled.game.content.ContentCatalog.fromRegistries();
        var projector = new NarrativeFactProjector(format, new NarrativeSourceLabeler(content, List.of(), format));
        var thread = new StoryThread(StoryThread.Kind.PROTECTION, StoryThread.Importance.NOTABLE, List.of(2L), "Unsupported");
        assertTrue(projector.project(ledger, List.of(thread)).isEmpty());
    }

    @Test
    void advocateBlockNamesNominatorNomineeAndRequiredBaseVote() {
        UUID advocate = UUID.randomUUID();
        UUID nominator = UUID.randomUUID();
        UUID protectedNominee = UUID.randomUUID();
        UUID abilityInstance = UUID.randomUUID();
        var ledger = new MatchLedger();
        ledger.statusApplication(new NightStatusApplicationRecord(1, 1, advocate, abilityInstance,
            "advocate_choose", protectedNominee, "advocate_protection"));
        ledger.nomination(new NominationRecord(1, 2, nominator, protectedNominee, 7));
        ledger.vote(new VoteRecord(1, 7, protectedNominee, advocate, VoteIntent.NO,
            true, false, false, false, null, null));
        var block = new QualificationBlockRecord(advocate, "advocate", "advocate_requires_base_yes",
            abilityInstance, "advocate_choose", "advocate_protection", 1);
        ledger.voteOutcome(1, 7, 3, protectedNominee, List.of(), List.of(), 4, 3, null,
            false, 4, false, List.of(block), VoteBoardRejectionReason.QUALIFICATION_BLOCKED);

        var thread = new PostGameNarrativeAnalyzer(new JournalFormatter(Map.of(
            advocate, "Alice", nominator, "Bob", protectedNominee, "Carol"))).analyze(ledger).getFirst();

        assertTrue(thread.narratorHint().contains("Bob nominated Carol"));
        assertTrue(thread.narratorHint().contains("Advocate protection"));
        assertTrue(thread.narratorHint().contains("valid base YES vote"));
        assertFalse(thread.narratorHint().contains("Carol's nomination"));
        assertEquals(List.of(1L, 2L, 3L, 4L), thread.supportingFacts());
    }

    @Test
    void deathAtOutcomeBoundaryIsOneThread() {
        var ledger = new MatchLedger();
        var death = new DeathRecord(victim, DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of());
        ledger.death(death);
        var gameOutcome = new net.methanium.veiled.game.session.state.GameOutcome(Team.BAD, "final_three", null);
        ledger.outcome(new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 2),
            new MatchOutcomeRecord(gameOutcome, 1, List.of(
                new PlayerFinalState(actor, true, null),
                new PlayerFinalState(nominee, true, null))));

        var threads = new PostGameNarrativeAnalyzer(format).analyze(ledger);

        assertEquals(1, threads.stream().filter(thread -> thread.kind() == StoryThread.Kind.NIGHT_DEATH
            || thread.kind() == StoryThread.Kind.OUTCOME).count());
        assertTrue(threads.getFirst().narratorHint().contains("Victory was evaluated immediately after this death"));
    }

    @Test
    void repeatedAdvocateBlocksMergeAndConnectPersistenceAfterDeath() {
        var ledger = new MatchLedger();
        UUID advocate = UUID.randomUUID();
        UUID protectedNominee = UUID.randomUUID();
        UUID firstNominator = UUID.randomUUID();
        UUID secondNominator = UUID.randomUUID();
        UUID firstAbility = UUID.randomUUID();
        UUID secondAbility = UUID.randomUUID();
        ledger.statusApplication(new NightStatusApplicationRecord(1, 1, advocate, firstAbility,
            "advocate_choose", protectedNominee, "advocate_protection"));
        ledger.nomination(new NominationRecord(1, 2, firstNominator, protectedNominee, 7));
        ledger.vote(new VoteRecord(1, 7, protectedNominee, advocate, VoteIntent.NO,
            true, false, false, false, null, null));
        ledger.voteOutcome(1, 7, 3, protectedNominee, List.of(), List.of(), 4, 3, null,
            false, 4, false, List.of(new QualificationBlockRecord(advocate, "advocate",
                "advocate_requires_base_yes", firstAbility, "advocate_choose", "advocate_protection", 1)),
            VoteBoardRejectionReason.QUALIFICATION_BLOCKED);
        ledger.statusApplication(new NightStatusApplicationRecord(2, 1, advocate, secondAbility,
            "advocate_choose", protectedNominee, "advocate_protection"));
        ledger.death(new DeathRecord(advocate, DeathCause.NIGHT_KILL, 2, MatchPhase.NIGHT_RESOLUTION, List.of()));
        ledger.nomination(new NominationRecord(2, 2, secondNominator, protectedNominee, 8));
        ledger.vote(new VoteRecord(2, 8, protectedNominee, advocate, VoteIntent.NO,
            false, false, false, false, null, null));
        ledger.voteOutcome(2, 8, 3, protectedNominee, List.of(), List.of(), 4, 3, null,
            false, 4, false, List.of(new QualificationBlockRecord(advocate, "advocate",
                "advocate_requires_base_yes", secondAbility, "advocate_choose", "advocate_protection", 2)),
            VoteBoardRejectionReason.QUALIFICATION_BLOCKED);

        var threads = new PostGameNarrativeAnalyzer(new JournalFormatter(Map.of(
            advocate, "Alice", firstNominator, "Bob", secondNominator, "Dave", protectedNominee, "Carol")))
            .analyze(ledger).stream().filter(thread -> thread.kind() == StoryThread.Kind.VOTE_QUALIFICATION).toList();

        assertEquals(1, threads.size());
        assertTrue(threads.getFirst().narratorHint().contains("died after selecting protection"));
        assertTrue(threads.getFirst().narratorHint().contains("protection remained active"));
        assertTrue(threads.getFirst().narratorHint().contains("Dave later nominated Carol"));
        assertTrue(threads.getFirst().supportingFacts().size() >= 9);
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
        ledger.nomination(new NominationRecord(1, 2, actor, nominee, 7));
        ledger.vote(vote());
        ledger.voteOutcome(1, mismatchedNomination ? 8 : 7, 3, nominee, List.of(victim), List.of(victim),
            yes, threshold, threshold, true, yes, bypass, List.of(), null);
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
