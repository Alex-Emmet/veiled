package net.methanium.veiled.game;

import static net.methanium.veiled.game.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.information.*;
import net.methanium.veiled.journal.JournalFormatter;
import net.methanium.veiled.journal.JournalInformationRenderer;
import net.methanium.veiled.journal.PostGameNarrativeAnalyzer;

class ExpandedJournalCausalityTest {
    @Test
    void mechanicalRegistrationSuppressionAndRevivalBecomeNarrativeFactsWithoutKnowledgeGrants() {
        var session = session("exorcist", "professor", "imp", "monk", "chef");
        session.advanceRound();
        var imp = session.players().get(2);
        var monk = session.players().get(3);
        monk.markDead();
        session.effects().apply(List.of(resolve(session, 0, "exorcist_choose", target(session, 2)),
            resolve(session, 1, "professor_revive", target(session, 3))), DeathCause.NIGHT_KILL);
        assertTrue(session.players().getFirst().knowledge().entries().isEmpty());
        assertTrue(session.players().get(1).knowledge().entries().isEmpty());
        var records = session.ledger().timeline().stream().map(RecordedFact::value).toList();
        assertEquals(2, records.stream().filter(RegistrationCheckRecord.class::isInstance).count());
        assertEquals(1, records.stream().filter(AbilitySuppressionRecord.class::isInstance).count());
        assertEquals(1, records.stream().filter(RevivalRecord.class::isInstance).count());
        var format = new JournalFormatter(Map.of(session.players().getFirst().id(), "Alice", session.players().get(1).id(), "Bob",
            imp.id(), "Carol", monk.id(), "Dave"), session.content());
        var threads = new PostGameNarrativeAnalyzer(format).analyze(session.ledger());
        assertTrue(threads.stream().anyMatch(thread -> thread.narratorHint().contains("Dave to life")));
        assertTrue(threads.stream().anyMatch(thread -> thread.narratorHint().contains("Carol registered as Imp")));
        assertTrue(threads.stream().anyMatch(thread -> thread.narratorHint().contains("recorded ability instances belonging to Carol")));
    }

    @Test
    void journalInformationRetainsChosenPairAndSafeClaimAbsenceMeaning() {
        var session = session("chambermaid", "monk", "chef", "imp", "poisoner");
        var first = session.players().get(1).id();
        var second = session.players().get(2).id();
        var renderer = new JournalInformationRenderer(new JournalFormatter(Map.of(first, "Alice", second, "Bob"), session.content()));
        for (int count = 0; count < 3; count++) {
            var observation = new Observation(ObservationType.COUNT_RESULT, session.players().getFirst().id(),
                InformationSubject.players(List.of(first, second)), InformationValue.integer(count), InformationValue.integer(count),
                InformationRecipientPolicy.ALIVE_OR_DEAD, 1, MatchPhase.NIGHT_RESOLUTION, "chambermaid_info", false, InformationProvenance.empty());
            String sentence = renderer.render(observation, observation.deliveredValue());
            assertTrue(sentence.contains("Alice"));
            assertTrue(sentence.contains("Bob"));
            assertTrue(sentence.contains(List.of("neither", "exactly one", "both").get(count)));
        }
        assertEquals("the Monk and the Chef were not selected for this game",
            renderer.render("snitch_safe_claims", InformationValue.roles(List.of("monk", "chef"))));
    }
}
