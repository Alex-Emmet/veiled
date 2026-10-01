package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.information.*;
import net.methanium.veiled.network.view.KnowledgeView;

class ExpandedKnowledgePresentationTest {
    @Test
    void chambermaidAndSeamstressRenderChosenPairAndGrammaticalResults() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var reference = LetterTestViews.reference();
            var game = LetterTestViews.game(reference, List.of());
            var subject = InformationSubject.players(List.of(LetterTestViews.ALICE, LetterTestViews.BOB));
            for (int count = 0; count < 3; count++) {
                var entry = new KnowledgeView(ObservationType.COUNT_RESULT, subject, InformationValue.integer(count),
                    "chambermaid_info", 1, MatchPhase.NIGHT_RESOLUTION);
                String text = KnowledgeSentenceFormatterTest.text(KnowledgeSentenceFormatter.format(reference, game, entry));
                assertTrue(text.contains("Alice"));
                assertTrue(text.contains("Bob"));
                assertTrue(text.startsWith(List.of("Neither", "Exactly one", "Both").get(count)));
                assertEquals(text, KnowledgeTextFormatter.format(game, entry).getString());
            }
            for (boolean same : List.of(true, false)) {
                var entry = new KnowledgeView(ObservationType.BOOLEAN_RESULT, subject, InformationValue.yesNo(same),
                    "seamstress_info", 1, MatchPhase.NIGHT_RESOLUTION);
                String text = KnowledgeSentenceFormatterTest.text(KnowledgeSentenceFormatter.format(reference, game, entry));
                assertTrue(text.contains("Alice and Bob"));
                assertTrue(text.contains(same ? "same team" : "different teams"));
                assertFalse(text.equals("Yes") || text.equals("No"));
            }
        }
    }

    @Test
    void safeClaimFactsRenderSingularPluralAndOxfordCommaWithoutLosingRoleLinks() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var reference = LetterTestViews.reference();
            var game = LetterTestViews.game(reference, List.of());
            for (String source : List.of("instigator_safe_claims", "snitch_safe_claims")) {
                for (var roles : List.of(List.of("monk"), List.of("monk", "chef"), List.of("monk", "chef", "steward"))) {
                    var entry = new KnowledgeView(ObservationType.ROLE_ABSENT, InformationSubject.none(), InformationValue.roles(roles),
                        source, 0, MatchPhase.STARTING);
                    String expected = switch (roles.size()) {
                        case 1 -> "You learn that the Monk was not selected for this game.";
                        case 2 -> "You learn that the Monk and the Chef were not selected for this game.";
                        default -> "You learn that the Monk, the Chef, and the Steward were not selected for this game.";
                    };
                    assertEquals(expected, KnowledgeTextFormatter.format(game, entry).getString());
                    var paragraphs = KnowledgeSentenceFormatter.format(reference, game, entry);
                    assertEquals(expected, KnowledgeSentenceFormatterTest.text(paragraphs));
                    assertEquals(roles.size(), KnowledgeSentenceFormatterTest.actions(paragraphs).size());
                }
            }
        }
    }

    @Test
    void newStartingSourcesAndNightwatchmanRenderSentences() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var reference = LetterTestViews.reference();
            var game = LetterTestViews.game(reference, List.of());
            var entries = List.of(
                entry("steward_info", InformationValue.player(LetterTestViews.ALICE)),
                entry("knight_info", InformationValue.players(List.of(LetterTestViews.ALICE, LetterTestViews.BOB))),
                entry("noble_info", InformationValue.players(List.of(LetterTestViews.ALICE, LetterTestViews.BOB, game.selfId()))),
                entry("shugenja_info", InformationValue.yesNo(true)),
                entry("shugenja_info", InformationValue.yesNo(false)),
                entry("nightwatchman_info", InformationValue.player(LetterTestViews.ALICE)));
            for (var entry : entries) {
                String letter = KnowledgeSentenceFormatterTest.text(KnowledgeSentenceFormatter.format(reference, game, entry));
                assertFalse(letter.contains("letter.veiled."));
                assertTrue(letter.endsWith("."));
                assertEquals(letter, KnowledgeTextFormatter.format(game, entry).getString());
            }
        }
    }

    private static KnowledgeView entry(String source, InformationValue value) {
        return new KnowledgeView(ObservationType.CUSTOM, InformationSubject.none(), value, source, 0, MatchPhase.STARTING);
    }
}
