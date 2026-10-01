package net.methanium.veiled.journal;

import net.methanium.veiled.game.information.InformationSubject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.NominationRecord;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.VoteRecord;
import net.methanium.veiled.game.information.InformationProvenance;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.information.registration.RegistrationResolution;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;
import org.junit.jupiter.api.Test;

class NarrativeDossierTest {
    @Test
    void outcomeRendersRecordedLivingRoles() {
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var actualRoles = List.of(
            new net.methanium.veiled.game.history.RoleSnapshot("imp", Team.BAD, RoleArchetype.INSTIGATOR),
            new net.methanium.veiled.game.history.RoleSnapshot("ravenkeeper", Team.GOOD, RoleArchetype.VILLAGER),
            new net.methanium.veiled.game.history.RoleSnapshot("godfather", Team.BAD, RoleArchetype.ACCOMPLICE));
        List<net.methanium.veiled.game.history.PlayerInitialState> initial = java.util.stream.IntStream.range(0, 3)
            .mapToObj(index -> new net.methanium.veiled.game.history.PlayerInitialState(ids.get(index), "VeiledDev" + index,
                index, actualRoles.get(index), actualRoles.get(index))).toList();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        var format = new JournalFormatter(Map.of());
        var outcome = new NarrativeOutcome("Evil", EnglishCatalog.plainText("win.veiled.bad.final_three"),
            initial.stream().map(player -> new NarrativeFinalPlayer(player.player(), true,
                format.role(player.actualRole().roleId()))).toList());
        var players = initial.stream().map(player -> new NarrativePlayerTruth(player.player(),
            format.role(player.actualRole().roleId()), format.role(player.apparentRole().roleId()))).toList();
        var dossier = new NarrativeDossier(players, List.of(), List.of(), List.of(), List.of(), List.of(), outcome, "");

        String rendered = new NarrativeDossierRenderer().render(dossier, new JournalFormatter(Map.of(
            ids.get(0), "VeiledDev0", ids.get(1), "VeiledDev1", ids.get(2), "VeiledDev2")));

        assertTrue(rendered.contains("VeiledDev0: Imp"));
        assertTrue(rendered.contains("VeiledDev1: Ravenkeeper"));
        assertTrue(rendered.contains("VeiledDev2: Godfather"));
        assertFalse(rendered.contains("standard_bad_final_three"));
        assertTrue(rendered.contains("living Instigator"));
    }

    @Test
    void eachFactUsesOneGlobalIncreasingId() {
        MatchLedger ledger = new MatchLedger();
        UUID recipient = UUID.randomUUID();
        ledger.observation(new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 5), new Observation(
            ObservationType.COUNT_RESULT, recipient, null, InformationValue.integer(2), InformationValue.integer(2),
            InformationRecipientPolicy.ALIVE_ONLY, 1, MatchPhase.NIGHT_RESOLUTION, "oracle_info", false));
        ledger.abilityDecision(new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 6),
            new net.methanium.veiled.game.history.AbilityDecisionRecord(recipient, UUID.randomUUID(), "butler_pick_master",
                net.methanium.veiled.game.history.AbilityDecisionRecord.DecisionKind.PASSED, null));

        assertEquals(List.of(1L, 2L), ledger.timeline().stream().map(RecordedFact::id).toList());
        assertEquals(2, ledger.latestFactId());
    }

    @Test
    void registrationProvenanceIsIncludedWithoutMarkingItAsDysfunction() {
        UUID subject = UUID.randomUUID();
        UUID observer = UUID.randomUUID();
        var actual = new RegistrationIdentity("recluse", Team.GOOD, RoleArchetype.BURDENER);
        var registered = new RegistrationIdentity("scarlet_woman", Team.BAD, RoleArchetype.ACCOMPLICE);
        Observation observation = new Observation(ObservationType.CUSTOM, observer, new InformationSubject.None(),
            InformationValue.candidateRole(List.of(observer, subject), "scarlet_woman"),
            InformationValue.candidateRole(List.of(observer, subject), "scarlet_woman"),
            InformationRecipientPolicy.ALIVE_ONLY, 1, MatchPhase.NIGHT_RESOLUTION, "investigator_info", false,
            new InformationProvenance(List.of(new RegistrationResolution(subject, actual, registered, "recluse")), Set.of()));
        MatchLedger ledger = new MatchLedger();
        ledger.observation(observation);

        StoryThread thread = new PostGameNarrativeAnalyzer(new JournalFormatter(Map.of(
            observer, "VeiledDev3", subject, "VeiledDev2"))).analyze(ledger).getFirst();
        assertEquals(StoryThread.Kind.INFORMATION_INTERACTION, thread.kind());
        assertTrue(thread.narratorHint().contains("VeiledDev2 was actually Recluse and registered as Scarlet Woman"));
        assertTrue(!observation.unreliable());
    }

    @Test
    void ghostVoteThreadReportsWhenTheVoteWasNotNeeded() {
        MatchLedger ledger = new MatchLedger();
        UUID nominee = UUID.randomUUID();
        for (int index = 0; index < 6; index++) {
            boolean ghost = index == 0;
            UUID voter = UUID.randomUUID();
            ledger.vote(new VoteRecord(2, 7, nominee, voter, VoteIntent.YES,
                !ghost, ghost, true, true, null, null));
        }
        ledger.vote(new VoteRecord(2, 8, nominee, UUID.randomUUID(), VoteIntent.YES,
            false, true, true, true, null, null));
        ledger.nomination(new NominationRecord(2, 0, UUID.randomUUID(), nominee, 7));
        ledger.voteOutcome(2, 7, 1, nominee, List.of(), List.of(), 6, 3, 3,
            true, 6, false, List.of(), null);

        var threads = new PostGameNarrativeAnalyzer(new JournalFormatter(Map.of(nominee, "VeiledDev3"))).analyze(ledger);
        assertTrue(threads.getFirst().narratorHint().contains("would still have qualified without it"));
        assertEquals(9, threads.getFirst().supportingFacts().getFirst());
    }

    @Test
    void ghostVoteThreadIdentifiesARequiredGhostVote() {
        MatchLedger ledger = new MatchLedger();
        UUID nominee = UUID.randomUUID();
        for (int index = 0; index < 3; index++) {
            boolean ghost = index == 0;
            ledger.vote(new VoteRecord(1, 4, nominee, UUID.randomUUID(), VoteIntent.YES,
                !ghost, ghost, true, true, null, null));
        }
        ledger.nomination(new NominationRecord(1, 0, UUID.randomUUID(), nominee, 4));
        ledger.voteOutcome(1, 4, 2, nominee, List.of(), List.of(), 3, 2, 3,
            true, 3, false, List.of(), null);

        StoryThread thread = new PostGameNarrativeAnalyzer(new JournalFormatter(Map.of())).analyze(ledger).getFirst();
        assertTrue(thread.narratorHint().contains("ghost voting was required for qualification"));
    }

    @Test
    void roleListKnowledgeBoundaryDoesNotRevealHolders() {
        String boundary = new KnowledgeBoundaryRenderer().describe(InformationValue.roles(List.of("recluse", "butler")));
        assertTrue(boundary.contains("no player identities were revealed"));
    }
}
