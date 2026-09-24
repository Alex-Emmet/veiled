package net.methanium.veiled.journal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.information.ObservationType;
import org.junit.jupiter.api.Test;

class NarratorNameRegistryTest {
    @Test
    void simplifiesDecorativeAndNumberedNames() {
        assertEquals("Alice", NarratorNameRegistry.simplify("xX_Al1ce_27_Xx"));
        assertEquals("Bob", NarratorNameRegistry.simplify("__B0b991"));
        assertEquals("Charlie", NarratorNameRegistry.simplify("Charlie_17"));
        assertEquals("R2d2", NarratorNameRegistry.simplify("R2D2"));
    }

    @Test
    void unreliableButCorrectInformationRemainsNotable() {
        UUID player = UUID.randomUUID();
        Observation observation = new Observation(ObservationType.COUNT_RESULT, player, null,
            InformationValue.integer(1), InformationValue.integer(1), InformationRecipientPolicy.ALIVE_ONLY,
            1, MatchPhase.NIGHT_RESOLUTION, "oracle_info", true);
        NarrativeLedger ledger = new NarrativeLedger();
        ledger.add(sequence -> new NarrativeFact.Information(sequence, 1, observation));

        List<StoryThread> threads = new PostGameNarrativeAnalyzer(
            new JournalFormatter(Map.of(player, "Alice"))).analyze(ledger);

        assertTrue(threads.getFirst().narratorHint().contains("happened to match the true server result"));
    }

    @Test
    void exactQualificationVoteBecomesTurningPoint() {
        UUID nominee = UUID.randomUUID();
        NarrativeLedger ledger = new NarrativeLedger();
        ledger.add(sequence -> new NarrativeFact.Vote(sequence, 2, nominee, 7, 4, 7,
            List.of(UUID.randomUUID(), UUID.randomUUID()), true));

        List<StoryThread> threads = new PostGameNarrativeAnalyzer(
            new JournalFormatter(Map.of(nominee, "Bob"))).analyze(ledger);

        assertEquals(StoryThread.Kind.DECISIVE_VOTE, threads.getFirst().kind());
        assertTrue(threads.getFirst().narratorHint().contains("exactly 7 effective YES votes"));
    }
}
