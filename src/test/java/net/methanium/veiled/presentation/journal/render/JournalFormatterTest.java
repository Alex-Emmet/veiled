package net.methanium.veiled.presentation.journal.render;

import net.methanium.veiled.presentation.journal.analysis.*;
import net.methanium.veiled.presentation.journal.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.history.MatchLedger;
import org.junit.jupiter.api.Test;

class JournalFormatterTest {
    @Test
    void formatterPreservesMinecraftUsername() {
        UUID player = UUID.randomUUID();
        JournalFormatter formatter = new JournalFormatter(Map.of(player, "VeiledDev3"));

        assertEquals("VeiledDev3", formatter.player(player));
    }

    @Test
    void unreliableButCorrectInformationRemainsNotable() {
        UUID player = UUID.randomUUID();
        Observation observation = new Observation(ObservationType.COUNT_RESULT, player, null,
            InformationValue.integer(1), InformationValue.integer(1), InformationRecipientPolicy.ALIVE_ONLY,
            1, MatchPhase.NIGHT_RESOLUTION, "oracle_info", true);
        MatchLedger ledger = new MatchLedger();
        ledger.observation(observation);

        List<StoryThread> threads = new PostGameNarrativeAnalyzer(
            new JournalFormatter(Map.of(player, "Alice"))).analyze(ledger);

        assertTrue(threads.getFirst().narratorHint().contains("the recorded information was unreliable"));
    }

    @Test
    void exactQualificationVoteBecomesTurningPoint() {
        UUID nominee = UUID.randomUUID();
        UUID nominator = UUID.randomUUID();
        MatchLedger ledger = new MatchLedger();
        ledger.nomination(new net.methanium.veiled.game.history.meeting.NominationRecord(2, 0, nominator, nominee, 0));
        ledger.voteOutcome(2, 0, 0, nominee, List.of(), List.of(UUID.randomUUID(), UUID.randomUUID()),
            7, 4, 7, true, 7, false, List.of(), null);

        List<StoryThread> threads = new PostGameNarrativeAnalyzer(
            new JournalFormatter(Map.of(nominee, "Bob", nominator, "Alice"))).analyze(ledger);

        assertEquals(StoryThread.Kind.VOTE_QUALIFICATION, threads.getFirst().kind());
        assertTrue(threads.getFirst().narratorHint().contains("qualified with exactly 7 effective YES votes"));
    }
}
