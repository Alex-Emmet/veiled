package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.LetterTranslations;
import net.methanium.veiled.client.screen.LetterTestViews;
import net.methanium.veiled.client.screen.book.reference.KnowledgeTextFormatter;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.history.meeting.VoteAuditResult;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;

class ProposedKnowledgePresentationTest {
    @Test void borrowedPotentialInformationAndNonInformationActionsRenderInBothLocales() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                var game = LetterTestViews.game(reference, List.of());
                for (String source : List.of("fortune_teller_info", "monk_protect", "none")) {
                    var value = source.equals("fortune_teller_info") ? InformationValue.yesNo(true) : InformationValue.text(source);
                    var packet = new net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue(game.selfId(),
                        ObservationType.CUSTOM, InformationSubject.player(LetterTestViews.ALICE), value, source);
                    var entry = new KnowledgeView(ObservationType.CUSTOM, InformationSubject.none(),
                        InformationValue.receivedInformation(packet), "potential_man_info", 2, MatchPhase.NIGHT_RESOLUTION);
                    String text = KnowledgeSentenceFormatterTest.text(KnowledgeSentenceFormatter.format(reference, game, entry));
                    assertFalse(text.contains("letter.veiled."), text);
                    assertFalse(text.contains("ability.veiled."), text);
                    assertFalse(text.contains("[[arg:"), text);
                    assertTrue(text.contains("Alice"), text);
                    assertTrue(text.contains("3"), text);
                    if (!source.equals("fortune_teller_info"))
                        assertTrue(text.contains(locale.equals("en_us") ? "no information" : "keine Information"), text);
                }
            }
        }
    }

    @Test
    void proposedReadingsRenderLocalizedResultsAndSourceNightInBothViews() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                var game = LetterTestViews.game(reference, List.of());
                var subject = InformationSubject.player(LetterTestViews.ALICE);
                var entries = new java.util.ArrayList<KnowledgeView>();
                for (var result : VoteAuditResult.values()) entries.add(new KnowledgeView(ObservationType.CUSTOM,
                    subject, result.value(), "auditor_info", 2, MatchPhase.NIGHT_RESOLUTION));
                for (boolean affected : List.of(false, true)) entries.add(new KnowledgeView(ObservationType.BOOLEAN_RESULT,
                    subject, InformationValue.yesNo(affected), "apothecary_info", 2, MatchPhase.NIGHT_RESOLUTION));
                for (var targets : List.of(List.<java.util.UUID>of(), List.of(LetterTestViews.BOB),
                        List.of(LetterTestViews.BOB, game.selfId()))) entries.add(new KnowledgeView(ObservationType.CUSTOM,
                    subject, InformationValue.players(targets), "infiltrator_info", 2, MatchPhase.NIGHT_RESOLUTION));
                for (var entry : entries) {
                    String text = KnowledgeSentenceFormatterTest.text(KnowledgeSentenceFormatter.format(reference, game, entry));
                    assertFalse(text.contains("letter.veiled."));
                    assertTrue(text.contains("Alice"));
                    assertTrue(text.contains("3"));
                    assertEquals(text, KnowledgeTextFormatter.format(game, entry).getString());
                    if (entry.value().equals(VoteAuditResult.NO_VOTES.value()))
                        assertTrue(text.contains(locale.equals("en_us") ? "No Votes" : "Keine Stimmen"));
                }
            }
        }
    }
}
